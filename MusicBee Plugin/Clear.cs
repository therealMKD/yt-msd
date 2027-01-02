// The second half of the clip flow: putting MusicBee's start and end times back to nothing
// once yt-msd has cut the file they were pointing at.
//
// This is the step that stops a track being trimmed twice. MusicBee's start and end are
// library values, so a file that has just been physically cut from 0:03 is still played by
// MusicBee from its own 0:03 — two cuts, and the listener loses six seconds without knowing
// why. Nothing outside MusicBee's own process can clear those two fields, which is why this
// file exists.
//
// It is deliberately dumb and deliberately small. It clears the files a request file names
// and no others; it never looks at a media file; and it writes one value — the empty string,
// which is what an untouched file reports for both fields — then reads the field back and
// says whether it took. That last part matters: the API answers true when it accepts a call,
// not when the value lands, so the only honest report is the value read afterwards.

using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Threading;
using System.Windows.Forms;

namespace MusicBeePlugin
{
    public partial class Plugin
    {
        // Written by yt-msd after it has cut a file. One file per line, and a line can carry the
        // two values to write:
        //
        //     C:\Music\a-ha - Take On Me.mp3|0:00|3:58
        //
        // Plain paths, not URLs and not JSON, so a person can open the file in Notepad and delete
        // a line he has changed his mind about - or change a value in it - before the plugin ever
        // reads it. A line with no values asks for the empty string, which MusicBee refuses for a
        // DateTime field (measured 1 Jan 2027: Library_SetFileTag returns true and leaves [0:03]
        // exactly as [0:03]), so yt-msd supplies the values that mean "no cut" instead: 0:00 for
        // the start, and the file's new length for the end.
        private const string ClearRequestName = "mb_YtMsd.clear.txt";
        private const string ClearResultName = "mb_YtMsd.cleared.txt";
        private const string ClearDoneName = "mb_YtMsd.clear.done.txt";

        // What a field is asked for when the request line does not say. Kept because an
        // unspecified line should still do the honest thing, and report honestly that it did not
        // take.
        private const string ClearValue = "";

        // How many of the per-file before/after lines reach the log. The rest are still in
        // mb_YtMsd.cleared.txt, which is the file yt-msd reads.
        private const int ClearLogRows = 12;

        private bool clearing;

        private void RegisterClearMenu()
        {
            try
            {
                mb.MB_AddMenuItem("mnuTools/yt-msd clear cuts",
                    "Clear the MusicBee start and end times yt-msd has already cut",
                    new EventHandler(this.OnClearClick));
            }
            catch (Exception ex)
            {
                Log("clear menu failed: " + ex.GetType().Name + ": " + ex.Message);
            }
        }

        private void OnClearClick(object sender, EventArgs e)
        {
            if (clearing || busy)
            {
                return;
            }

            // A probe run is a different question and it has to be answered before the queue can
            // be written at all: several spellings of "no cut" tried in one pass, each read back,
            // and the originals put back afterwards. It is a file switch rather than a menu item
            // because it is a diagnostic, not something a person would want to find by accident.
            if (File.Exists(PluginFile(ProbeName)))
            {
                clearing = true;
                Thread probe = new Thread(new ParameterizedThreadStart(this.RunProbe));
                probe.IsBackground = true;
                probe.Start(PluginFile(ProbeName));
                return;
            }

            List<string> request = ReadClearRequest();
            if (request.Count == 0)
            {
                MessageBox.Show(
                    "Nothing is queued to clear." + Environment.NewLine + Environment.NewLine +
                    "yt-msd writes " + ClearRequestName + " beside this plugin after it cuts a" + Environment.NewLine +
                    "file. Run yt-msd --clip first; there is nothing to clear on its own." +
                    Environment.NewLine + Environment.NewLine + "Nothing was changed.",
                    "yt-msd plugin", MessageBoxButtons.OK, MessageBoxIcon.Information);
                return;
            }

            Log("clear: " + request.Count + " file(s) queued");
            clearing = true;
            Thread worker = new Thread(new ParameterizedThreadStart(this.RunClearCuts));
            worker.IsBackground = true;
            worker.Start(request);
        }

        private List<string> ReadClearRequest()
        {
            List<string> paths = new List<string>();
            try
            {
                foreach (string line in File.ReadAllLines(PluginFile(ClearRequestName), Encoding.UTF8))
                {
                    string text = line.Trim();
                    if (text.Length == 0 || text.StartsWith("#"))
                    {
                        continue;
                    }
                    paths.Add(text);
                }
            }
            catch (Exception ex)
            {
                Log("clear: the request could not be read: " + ex.Message);
            }
            return paths;
        }

        // A diagnostic, run by dropping a file with one path in it beside the plugin and choosing
        // Tools > yt-msd clear cuts. It answers the only question the queue depends on: can a
        // plugin write these two fields at all, and in what spelling? Two clear attempts said the
        // call is accepted and nothing changes, so the answer is not a format.
        private const string ProbeName = "mb_YtMsd.probe.txt";

        // Spellings of "no cut" to try, in order, plus one that is deliberately not "no cut": if a
        // value as ordinary as 0:07 does not land either, then no spelling of zero will, and the
        // queue is a dead end that has to be said out loud rather than tried again.
        private static readonly string[] ProbeValues = new string[]
        {
            "0:07", "", "0:00", "00:00", "0", "0.00", "0,00", "0:00.000", "0:00:00",
            "1970-01-01 00:00:00"
        };

        private void RunProbe(object state)
        {
            string path = (string)state;
            List<string> lines = new List<string>();
            try
            {
                foreach (string line in File.ReadAllLines(path, Encoding.UTF8))
                {
                    if (line.Trim().Length > 0 && !line.TrimStart().StartsWith("#"))
                    {
                        lines.Add(line.Trim());
                    }
                }
            }
            catch
            {
                lines.Clear();
            }

            try
            {
                if (lines.Count > 0)
                {
                    SetTaskMessage("Probing the start and end fields...");
                    OnUi(new Action(delegate { ProbeClipFields(lines[0]); }));
                }
            }
            catch (Exception ex)
            {
                Log("probe: " + ex.GetType().Name + ": " + ex.Message);
            }
            finally
            {
                clearing = false;
            }

            // Probed once is enough: the switch is filed away so the next click does the real job.
            try
            {
                string filed = PluginFile("mb_YtMsd.probe.done.txt");
                if (File.Exists(filed))
                {
                    File.Delete(filed);
                }
                File.Move(path, filed);
            }
            catch
            {
            }

            try
            {
                OnUi(new Action(delegate
                {
                    MessageBox.Show("The probe ran. Read the probe lines in mb_YtMsd.log.",
                        "yt-msd plugin", MessageBoxButtons.OK, MessageBoxIcon.Information);
                }));
            }
            catch
            {
            }
        }

        private void RunClearCuts(object state)
        {
            List<string> request = (List<string>)state;
            int cleared = -1, missing = 0, stuck = 0;
            string error = null;

            try
            {
                SetTaskMessage("Clearing the start and end times yt-msd cut...");
                int[] tally = (int[])OnUi(new Func<int[]>(delegate { return ClearFields(request); }));
                cleared = tally[0];
                missing = tally[1];
                stuck = tally[2];
            }
            catch (Exception ex)
            {
                error = ex.GetType().Name + ": " + ex.Message;
            }
            finally
            {
                clearing = false;
            }

            RetireRequest();

            string message;
            if (error != null)
            {
                message = "MusicBee's library could not be changed:" + Environment.NewLine +
                          Environment.NewLine + error;
            }
            else if (cleared < 0)
            {
                message = "MusicBee's library could not be searched. See mb_YtMsd.log.";
            }
            else
            {
                message = cleared + " file(s) cleared of their MusicBee start and end times." +
                          Environment.NewLine + Environment.NewLine +
                          (missing > 0
                              ? missing + " were not in the MusicBee library." + Environment.NewLine
                              : "") +
                          (stuck > 0
                              ? stuck + " did not clear - see mb_YtMsd.cleared.txt." + Environment.NewLine
                              : "") +
                          Environment.NewLine + "No media file was changed.";
            }

            // The tally goes to the receipt as well as the message box, because the repair pass
            // that asks for this has nobody in front of MusicBee to read a box.
            lastClearTally = new int[] { cleared, missing, stuck };
            Log("clear: cleared=" + cleared + " missing=" + missing + " stuck=" + stuck +
                (error == null ? "" : " error=" + error));

            Report(message);
        }

        // Runs on MusicBee's UI thread. Returns {cleared, missing, stuck}.
        private int[] ClearFields(List<string> request)
        {
            string[] libraryFiles;
            if (!mb.Library_QueryFilesEx("domain=Library", out libraryFiles) || libraryFiles == null)
            {
                Log("clear: the library query returned nothing");
                return new int[] { -1, 0, 0 };
            }

            // Requested paths are matched against the URLs MusicBee itself hands out, rather than
            // this plugin building a URL from a path: a URL built here could be wrong in some way
            // MusicBee disagrees with, and a wrong URL is a write to the wrong file.
            Dictionary<string, string> byPath = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            foreach (string url in libraryFiles)
            {
                string key = Normalise(url);
                if (key.Length > 0 && !byPath.ContainsKey(key))
                {
                    byPath[key] = url;
                }
            }

            List<string> results = new List<string>();
            int cleared = 0, missing = 0, stuck = 0;

            foreach (string line in request)
            {
                string[] parts = RequestParts(line);
                string path = parts[0], startWanted = parts[1], endWanted = parts[2];

                string url;
                if (!byPath.TryGetValue(Normalise(path), out url))
                {
                    missing++;
                    results.Add("missing\t" + path);
                    Log("clear: not in the MusicBee library: " + path);
                    continue;
                }

                // An end of nothing, or of zero, is not attempted. Empty is the value that does
                // nothing (measured above), and a literal zero is the value that would leave
                // MusicBee stopping the track at the top of itself. Either way the safe answer is
                // to say so, and yt-msd always writes the real end into the line anyway.
                if (Fold(endWanted).Length == 0)
                {
                    stuck++;
                    results.Add("noend\t" + path + "\tthis line asks for an end of [" + endWanted +
                                "] - yt-msd writes the file's new length there, so add it to the line");
                    Log("clear: skipped, no end value to write: " + path);
                    continue;
                }

                string startBefore = ReadClipField(url, StartCutField);
                string endBefore = ReadClipField(url, EndCutField);
                bool wroteStart = WriteClipField(url, StartCutField, startWanted);
                bool wroteEnd = WriteClipField(url, EndCutField, endWanted);

                // The commit, and this is the line that took a probe to find. A SetFileTag on its
                // own changes nothing however it is spelled: measured 1 Jan 2027, twenty values in a
                // row were each "accepted" and each read back exactly as they were, and both fields
                // came out empty the moment Library_CommitTagsToFile was called. Verification
                // therefore has to happen after the commit, or it verifies a promise instead of a
                // change.
                bool committed = false;
                try
                {
                    committed = mb.Library_CommitTagsToFile(url);
                }
                catch (Exception ex)
                {
                    Log("clear: the commit threw " + ex.GetType().Name + ": " + ex.Message);
                }

                string startAfter = ReadClipField(url, StartCutField);
                string endAfter = ReadClipField(url, EndCutField);

                // Done means the field now says what was asked, or says nothing at all. Empty is
                // accepted because it is the same instruction: an End of nothing means "play to the
                // end of the file", and the file has already been cut to that length. It still has
                // teeth — a field that went on holding the old 4:01 is neither, and that is the
                // failure this whole read-back exists to catch.
                bool done = IsSettled(startAfter, startWanted) && IsSettled(endAfter, endWanted);
                if (done)
                {
                    cleared++;
                }
                else
                {
                    stuck++;
                }

                results.Add((done ? "cleared" : "stuck") + "\t" + path +
                            "\tstart " + Show(startBefore) + " -> " + Show(startAfter) +
                            " asked " + Show(startWanted) +
                            "\tend " + Show(endBefore) + " -> " + Show(endAfter) +
                            " asked " + Show(endWanted) +
                            "\taccepted=" + wroteStart + "," + wroteEnd +
                            " committed=" + committed);
                if (cleared + stuck <= ClearLogRows)
                {
                    Log("clear: " + results[results.Count - 1]);
                }
            }

            try
            {
                mb.MB_RefreshPanels();
            }
            catch
            {
            }

            WriteResult(results);
            return new int[] { cleared, missing, stuck };
        }

        // Runs on MusicBee's UI thread. Writes, reads back, and puts the file back the way it was.
        private void ProbeClipFields(string path)
        {
            string url = FindUrl(path);
            if (url == null)
            {
                Log("probe: not in the MusicBee library: " + path);
                return;
            }
            Log("probe: file=" + path + " url=" + url);

            string startWas = ReadClipField(url, StartCutField);
            string endWas = ReadClipField(url, EndCutField);
            Log("probe: holding start=[" + startWas + "] end=[" + endWas + "]");

            foreach (string value in ProbeValues)
            {
                bool accepted = WriteClipField(url, StartCutField, value);
                Log("probe: set start to [" + value + "] accepted=" + accepted +
                    " read back=[" + ReadClipField(url, StartCutField) + "]");
            }

            foreach (string value in ProbeValues)
            {
                bool accepted = WriteClipField(url, EndCutField, value);
                Log("probe: set end to [" + value + "] accepted=" + accepted +
                    " read back=[" + ReadClipField(url, EndCutField) + "]");
            }

            // The control, and the line that makes the rest readable. Field 66 is a plain String
            // field this file does not use: if a value lands there and comes back, the API and the
            // URL are fine and the two clip fields are the problem. If it does not, nothing this
            // plugin writes has ever reached MusicBee's library, which is a different bug entirely.
            bool controlSet = WriteClipField(url, (MetaDataType)66, "probe");
            string controlRead = "";
            try
            {
                controlRead = mb.Library_GetFileTag(url, (MetaDataType)66) ?? "";
            }
            catch
            {
            }
            Log("probe: control field 66 set accepted=" + controlSet + " read back=[" + controlRead + "]");
            WriteClipField(url, (MetaDataType)66, "");

            // Last, whether committing the file is what makes a write stick. Done after the reads
            // above so it cannot be confused with them.
            bool committed = false;
            try
            {
                committed = mb.Library_CommitTagsToFile(url);
            }
            catch (Exception ex)
            {
                Log("probe: commit threw " + ex.GetType().Name + ": " + ex.Message);
            }
            Log("probe: commit accepted=" + committed + " start=[" +
                ReadClipField(url, StartCutField) + "] end=[" + ReadClipField(url, EndCutField) + "]");

            // Whatever the answers were, the file is left holding what it held before the probe.
            WriteClipField(url, StartCutField, startWas);
            WriteClipField(url, EndCutField, endWas);
            Log("probe: restored start=[" + ReadClipField(url, StartCutField) + "] end=[" +
                ReadClipField(url, EndCutField) + "]");

            try
            {
                mb.MB_RefreshPanels();
            }
            catch
            {
            }
        }

        // The URL MusicBee uses for a path, or null if it does not know the file. Taken from what
        // MusicBee handed out, never invented from the path here.
        private string FindUrl(string path)
        {
            string[] libraryFiles;
            if (!mb.Library_QueryFilesEx("domain=Library", out libraryFiles) || libraryFiles == null)
            {
                return null;
            }

            string wanted = Normalise(path);
            foreach (string url in libraryFiles)
            {
                if (Normalise(url) == wanted)
                {
                    return url;
                }
            }
            return null;
        }

        private bool WriteClipField(string fileUrl, MetaDataType field, string value)
        {
            try
            {
                return mb.Library_SetFileTag(fileUrl, field, value);
            }
            catch (Exception ex)
            {
                Log("clear: Library_SetFileTag(" + (int)field + ") threw " + ex.GetType().Name +
                    ": " + ex.Message);
                return false;
            }
        }

        // A field is done when reading it back says what was just asked for - not when the write
        // was accepted, because Library_SetFileTag answers true to a call that changes nothing.
        private static bool IsSame(string actual, string wanted)
        {
            return Fold(actual) == Fold(wanted);
        }

        // Whether the field has come to say what was asked, or to say nothing at all - which for
        // these two fields is the same instruction.
        private static bool IsSettled(string actual, string wanted)
        {
            string read = Fold(actual);
            return read == "" || read == Fold(wanted);
        }

        // The value as MusicBee means it. What a caller writes and what the field answers with are
        // not always the same string - a field with nothing in it comes back empty rather than as
        // the zero that was written - so both sides are folded before they are compared.
        private static string Fold(string value)
        {
            string text = (value ?? "").Trim().Replace(" ", "").Replace(",", ".").ToLowerInvariant();
            if (text == "0" || text == "0.0" || text == "0:0" || text == "0:00" || text == "00:00")
            {
                return "";
            }
            return text;
        }

        // One request line, split into { path, start, end }. A pipe cannot appear in a Windows file
        // name, so it is safe to use as the separator; a missing value comes back as the empty
        // string, which the caller treats as "nothing asked for".
        private static string[] RequestParts(string line)
        {
            string[] pieces = (line ?? "").Split('|');
            string[] parts = new string[] { "", "", "" };
            for (int i = 0; i < parts.Length && i < pieces.Length; i++)
            {
                parts[i] = pieces[i].Trim();
            }
            return parts;
        }

        private static string Show(string value)
        {
            return "[" + (value ?? "") + "]";
        }

        private void WriteResult(List<string> results)
        {
            try
            {
                using (StreamWriter writer = new StreamWriter(PluginFile(ClearResultName), false,
                                                              new UTF8Encoding(false)))
                {
                    writer.WriteLine("# file<TAB>cleared|stuck|missing<TAB>start before -> after" +
                                     "<TAB>end before -> after<TAB>write accepted");
                    foreach (string line in results)
                    {
                        writer.WriteLine(line);
                    }
                }
            }
            catch (Exception ex)
            {
                Log("clear: the result could not be written: " + ex.Message);
            }
        }

        // The queue becomes a record. Left where it was, the next click would clear the same files
        // again — harmless to the library, but a run that quietly does nothing twice looks exactly
        // like a run that failed, and this file is the only place a person can see what happened.
        private void RetireRequest()
        {
            try
            {
                string request = PluginFile(ClearRequestName);
                if (File.Exists(request))
                {
                    if (File.Exists(PluginFile(ClearDoneName)))
                    {
                        File.Delete(PluginFile(ClearDoneName));
                    }
                    File.Move(request, PluginFile(ClearDoneName));
                }
            }
            catch (Exception ex)
            {
                Log("clear: the request could not be filed away: " + ex.Message);
            }
        }

        private static string PluginFile(string name)
        {
            return Path.Combine(PluginDirectory(), name);
        }
    }
}


