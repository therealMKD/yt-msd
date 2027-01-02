// The half of the plugin that listens, so a console program can ask for the two things only MusicBee's
// process can do. Everything else this plugin does begins with a person clicking a menu item.

using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Threading;
using System.Windows.Forms;

namespace MusicBeePlugin
{
    public partial class Plugin
    {
        private const string TaskRequestName = "mb_YtMsd.task.txt";
        private const string TaskResultName = "mb_YtMsd.task.done.txt";
        private const string ReadyName = "mb_YtMsd.ready.txt";

        // How often to look for a request. A folder check once a second is nothing beside a library
        // query, and it is what lets an hour-long repair run go without a second pair of hands: each
        // request arrives when the pass reaches the step that needs it.
        private const int TaskPollIntervalMs = 1000;

        // A pool timer rather than a WinForms one - see the note at the top of this file for the
        // measured reason. `ticking` keeps two ticks off the same request when the disk is slow;
        // `taskBusy` is held by the worker until its job is actually done.
        private System.Threading.Timer taskTimer;
        private int ticking;

        // True while a job yt-msd asked for is running. Every message box this plugin has is skipped
        // when it is set, which is the whole difference between a click and a request. Volatile on
        // purpose: it is set on the job's thread and read wherever a report is made.
        private volatile bool quiet;

        // Volatile for the same reason - written by the worker thread, read by the thread that ticks,
        // and a job yt-msd asked for twice because one read stale would clear a library twice over.
        private volatile bool taskBusy;

        // What the last scan or clear came to, so the thread that ran it can put the same numbers in
        // the receipt yt-msd reads.
        private int lastClipFound = -1;
        private int[] lastClearTally;

        // Called from Initialise. The poll runs on a pool thread, so it does not matter which thread
        // MusicBee loaded the plugin on - and it matters that it does not matter, because the thread it
        // chose has no message loop to raise a WinForms timer's Tick on.
        private void StartTaskWatcher()
        {
            try
            {
                taskTimer = new System.Threading.Timer(OnTaskTick, null,
                                                       TaskPollIntervalMs, TaskPollIntervalMs);
                WriteReadyFile();
                Log("tasks: listening in " + PluginDirectory());
            }
            catch (Exception ex)
            {
                Log("tasks: could not start listening: " + ex.GetType().Name + ": " + ex.Message);
            }
        }

        private void StopTaskWatcher()
        {
            try
            {
                if (taskTimer != null)
                {
                    // Not disposed with a wait: a clear that is halfway through a library must be
                    // allowed to finish and write its receipt, and Close() is the wrong place to block
                    // MusicBee on it. Nothing new is picked up from here on.
                    taskTimer.Dispose();
                    taskTimer = null;
                }
            }
            catch
            {
            }

            RemoveReadyFile();
        }

        private void OnTaskTick(object state)
        {
            string task = null;
            if (Interlocked.CompareExchange(ref ticking, 1, 0) != 0)
            {
                // A tick is still looking. Nothing is lost by leaving this one: the request stays where
                // it is and the next tick finds it.
                return;
            }

            try
            {
                if (taskBusy || busy || clipping || clearing)
                {
                    // Something else is in the library. The request stays where it is and the next tick
                    // finds it - a job yt-msd asked for is never dropped.
                    return;
                }

                string path = PluginFile(TaskRequestName);
                if (!File.Exists(path))
                {
                    return;
                }

                task = ReadTaskRequest(path);
                if (task == null)
                {
                    // Nothing readable in it yet. Tried again next tick rather than deleted: a request
                    // this plugin throws away is a step of a repair run that simply never happened.
                    return;
                }

                File.Delete(path);
                taskBusy = true;
            }
            catch (Exception ex)
            {
                // A file that would not open is retried, not fatal. And nothing may leave this method
                // at all: an exception that reaches a pool timer's thread takes the whole of MusicBee
                // down with it, library and all.
                Log("tasks: the request could not be read: " + ex.GetType().Name + ": " + ex.Message);
                task = null;
            }
            finally
            {
                Interlocked.Exchange(ref ticking, 0);
            }

            if (task == null)
            {
                return;
            }

            Log("tasks: " + task + " asked for by yt-msd");
            Thread worker = new Thread(new ParameterizedThreadStart(this.RunTask));
            worker.IsBackground = true;
            worker.Start(task);
        }

        // The first real word in the request file, or null when there is not one to read.
        private string ReadTaskRequest(string path)
        {
            try
            {
                foreach (string line in File.ReadAllLines(path))
                {
                    string text = (line ?? "").Trim();
                    if (text.Length == 0 || text.StartsWith("#"))
                    {
                        continue;
                    }
                    return text.Split(new char[] { ' ', '\t' }, 2)[0].ToLowerInvariant();
                }
            }
            catch
            {
            }
            return null;
        }

        private void RunTask(object state)
        {
            string task = (string)state;
            quiet = true;
            try
            {
                if (task == "scan")
                {
                    lastClipFound = -1;
                    RunClipScan();
                    WriteTaskResult(task, lastClipFound >= 0 ? "ok" : "error",
                        "found=" + lastClipFound);
                }
                else if (task == "clear")
                {
                    RunClearTask();
                }
                else if (task == "rescan")
                {
                    int added;
                    try
                    {
                        added = Rescan(Config.Load(this));
                    }
                    catch (Exception ex)
                    {
                        WriteTaskResult(task, "error",
                            "error=" + ex.GetType().Name + " " + ex.Message);
                        return;
                    }
                    WriteTaskResult(task, "ok", "added=" + added);
                }
                else
                {
                    WriteTaskResult(task, "error", "error=no yt-msd job by that name");
                }
            }
            catch (Exception ex)
            {
                Log("tasks: " + task + " threw " + ex.GetType().Name + ": " + ex.Message);
                WriteTaskResult(task, "error", "error=" + ex.GetType().Name + " " + ex.Message);
            }
            finally
            {
                quiet = false;
                taskBusy = false;
            }
        }

        // The clear, asked for by a console rather than a click. The queue is the same file the menu
        // reads. Two things differ: nobody is asked a question, and an empty queue is an answer rather
        // than a mistake - yt-msd writes that file only when it has cut something, so nothing queued
        // means nothing was cut.
        private void RunClearTask()
        {
            // The field probe is a diagnostic with a file switch, and it is deliberately not reachable
            // from here: an automated run must not find itself writing test values into a real library
            // because somebody left a probe file beside the plugin last week.
            if (File.Exists(PluginFile(ProbeName)))
            {
                WriteTaskResult("clear", "error",
                    "error=" + ProbeName + " is present - run Tools > yt-msd clear cuts once, then delete the .done file");
                return;
            }

            List<string> request = ReadClearRequest();
            if (request.Count == 0)
            {
                WriteTaskResult("clear", "ok", "queued=0 cleared=0 missing=0 stuck=0");
                return;
            }

            lastClearTally = null;
            RunClearCuts(request);
            int[] tally = lastClearTally ?? new int[] { -1, 0, 0 };
            WriteTaskResult("clear", tally[0] >= 0 ? "ok" : "error",
                "queued=" + request.Count + " cleared=" + tally[0] +
                " missing=" + tally[1] + " stuck=" + tally[2]);
        }

        // The answer yt-msd reads. One line, tab separated, overwritten each time - and written last,
        // after the work is done, so a file that exists is a finished job.
        private void WriteTaskResult(string task, string outcome, string detail)
        {
            Log("tasks: " + task + " " + outcome + " " + detail);
            try
            {
                File.WriteAllText(PluginFile(TaskResultName),
                    task + "\t" + outcome + "\t" + detail + "\t" +
                    DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + "\t" + ProcessPid());
            }
            catch (Exception ex)
            {
                Log("tasks: the receipt could not be written: " + ex.Message);
            }
        }

        // A message box, unless yt-msd asked for this instead of a person. Clicked jobs keep every word
        // they have always said.
        private void Report(string message)
        {
            if (quiet)
            {
                return;
            }

            try
            {
                OnUi(new Action(delegate
                {
                    MessageBox.Show(message, "yt-msd plugin", MessageBoxButtons.OK,
                        MessageBoxIcon.Information);
                }));
            }
            catch
            {
            }
        }

        private void WriteReadyFile()
        {
            try
            {
                File.WriteAllText(PluginFile(ReadyName),
                    ProcessPid() + "\t" + DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + "\t" +
                    about.VersionMajor + "." + about.VersionMinor + "." + about.Revision);
            }
            catch (Exception ex)
            {
                Log("ready: could not be written: " + ex.Message);
            }
        }

        // Deleted rather than left for yt-msd to find: a ready file for a MusicBee that has gone is the
        // one state where a wrong answer is worse than no answer.
        private void RemoveReadyFile()
        {
            try
            {
                string path = PluginFile(ReadyName);
                if (File.Exists(path))
                {
                    File.Delete(path);
                }
            }
            catch
            {
            }
        }

        private static string ProcessPid()
        {
            try
            {
                return Process.GetCurrentProcess().Id.ToString();
            }
            catch
            {
                return "0";
            }
        }
    }
}
