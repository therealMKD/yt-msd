// The clip half of the yt-msd plugin: finding the files MusicBee has been told to
// start or stop early, and saying so in a file yt-msd can read.
//
// MusicBee's start and end times are library values, not tags. Nothing about them is
// written into the file, which is why a track that plays from 0:12 on the desktop plays
// from 0:00 on every other device, and why the only way to make the cut real is to cut
// the file somewhere else and then tell MusicBee to stop clipping it. This plugin is the
// only thing in this project that runs inside MusicBee's process, so it is the only thing
// that can read those two numbers - and, later, the only thing that can clear them.
//
// The official header vendored in this folder does not name either field. MusicBee keeps
// its own field numbers in MusicBee.Media.TagCode, and reading that enum out of
// MusicBee.exe gives:
//
//     70  PlaybackStartTime
//     71  PlaybackEndTime
//
// That is the same numbering the header's MetaDataType already uses - TrackTitle 65,
// Album 30, Artist 32, Artwork 40, Origin 67, Publisher 73 all match exactly - the header
// simply stops naming fields after Origin and resumes at Publisher, leaving 68 to 72
// unlabelled. Passing the number is therefore enough, and Setting_GetFieldName is the
// proof: it answers with MusicBee's own label for whatever number it is handed.
//
// This pass only reads. It writes mb_YtMsd.clip.json next to the plugin and nothing else.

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
        // MusicBee.Media.TagCode.PlaybackStartTime and .PlaybackEndTime. Not in the
        // vendored header, so spelled as numbers, with the label of each one logged at
        // runtime in case a future MusicBee ever moves them.
        private const MetaDataType StartCutField = (MetaDataType)70;
        private const MetaDataType EndCutField = (MetaDataType)71;

        // How many of the found rows get written to the log, and how many untouched
        // files are sampled. The sample is what shows what "no cut point" looks like -
        // an empty string, or a zero, which are not the same thing to a parser.
        private const int ClipLogRows = 8;
        private const int ClipLogSample = 3;

        private bool clipping;

        private static string ClipReportPath()
        {
            return Path.Combine(PluginDirectory(), "mb_YtMsd.clip.json");
        }

        private void RegisterClipMenu()
        {
            try
            {
                mb.MB_AddMenuItem("mnuTools/yt-msd clip", "List files with a MusicBee cut point",
                    new EventHandler(this.OnClipClick));
            }
            catch (Exception ex)
            {
                Log("clip menu failed: " + ex.GetType().Name + ": " + ex.Message);
            }
        }

        private void OnClipClick(object sender, EventArgs e)
        {
            if (clipping || busy)
            {
                return;
            }

            clipping = true;
            Thread worker = new Thread(new ThreadStart(this.RunClipScan));
            worker.IsBackground = true;
            worker.Start();
        }

        // The waiting stays off MusicBee's thread; only the library calls are handed back
        // to it, which is the same split the rescan uses.
        private void RunClipScan()
        {
            int found = -1;
            string error = null;

            try
            {
                SetTaskMessage("Looking for files with a MusicBee cut point...");
                found = (int)OnUi(new Func<int>(this.ScanClipPoints));
            }
            catch (Exception ex)
            {
                error = ex.GetType().Name + ": " + ex.Message;
            }
            finally
            {
                clipping = false;
            }

            string message;
            if (error != null)
            {
                message = "The MusicBee library could not be searched:" + Environment.NewLine +
                          Environment.NewLine + error;
            }
            else if (found < 0)
            {
                message = "MusicBee's library could not be searched. See mb_YtMsd.log.";
            }
            else if (found == 0)
            {
                message = "No file in the MusicBee library has a start or end time set." +
                          Environment.NewLine + Environment.NewLine + "Nothing was changed.";
            }
            else
            {
                message = found + " file(s) in the MusicBee library have a start or end time set." +
                          Environment.NewLine + Environment.NewLine +
                          "Written to:" + Environment.NewLine + "  " + ClipReportPath() +
                          Environment.NewLine + Environment.NewLine + "Nothing was changed.";
            }

            // Reported to the console as well as to a message box: a repair run asks for this
            // without anyone standing in front of MusicBee, and the number it needs is the number
            // the receipt carries.
            lastClipFound = found;
            Log("clip scan: found=" + found + (error == null ? "" : " error=" + error));

            Report(message);
        }

        // Runs on MusicBee's UI thread.
        private int ScanClipPoints()
        {
            string[] libraryFiles;
            if (!mb.Library_QueryFilesEx("domain=Library", out libraryFiles) || libraryFiles == null)
            {
                Log("clip scan: the library query returned nothing");
                return -1;
            }

            Log("clip scan: " + libraryFiles.Length + " file(s) in the library");

            // MusicBee's own label for each number is the proof that 70 and 71 are still
            // the two fields this was written against. Logged, and written into the report,
            // so a renumbering by some future MusicBee shows up as a wrong label rather
            // than as the wrong number of seconds cut off a file.
            string startLabel = FieldName((int)StartCutField);
            string endLabel = FieldName((int)EndCutField);
            Log("clip scan: fields " + (int)StartCutField + "=" + startLabel + " (" +
                FieldKind((int)StartCutField) + "), " + (int)EndCutField + "=" + endLabel + " (" +
                FieldKind((int)EndCutField) + ")");

            if (libraryFiles.Length > 0)
            {
                ProbeFields(libraryFiles[0]);
            }

            List<string[]> rows = new List<string[]>();
            List<string[]> samples = new List<string[]>();
            int unreadable = 0;

            foreach (string url in libraryFiles)
            {
                string start = ReadClipField(url, StartCutField);
                string end = ReadClipField(url, EndCutField);

                if (start == null || end == null)
                {
                    unreadable++;
                }

                // Untouched files are sampled because the shape of "no cut point" - an
                // empty string, or a zero, or a null from a field that cannot be read -
                // is what a parser has to tell apart, and a library full of cuts would
                // otherwise never say.
                if (samples.Count < ClipLogSample && !HasCut(start) && !HasCut(end))
                {
                    samples.Add(new string[] { Normalise(url), start ?? "", end ?? "", PropertyOf(url, FilePropertyType.Duration) });
                }

                if (!HasCut(start) && !HasCut(end))
                {
                    continue;
                }

                rows.Add(new string[] { Normalise(url), start ?? "", end ?? "", PropertyOf(url, FilePropertyType.Duration) });
            }

            for (int i = 0; i < samples.Count; i++)
            {
                Log("clip sample (untouched): start=[" + samples[i][1] + "] end=[" + samples[i][2] +
                    "] duration=[" + samples[i][3] + "] " + samples[i][0]);
            }

            for (int i = 0; i < rows.Count && i < ClipLogRows; i++)
            {
                Log("clip " + rows[i][0] + " start=[" + rows[i][1] + "] end=[" + rows[i][2] +
                    "] duration=[" + rows[i][3] + "]");
            }

            Log("clip scan: " + rows.Count + " file(s) with a cut point, " + unreadable +
                " file(s) the fields could not be read for");

            WriteClipReport(rows, samples, startLabel, endLabel);
            return rows.Count;
        }

        // What fields 66 to 73 actually are and hold, on one file, in MusicBee's own
        // words. The two numbers this tool needs sit in the middle of that range, and the
        // numbers either side of them are known labels - so if 70 answers as something
        // that is not PlaybackStartTime, or if a cut point appears under a different
        // number, this log line says so on the one run that is ever needed.
        private void ProbeFields(string fileUrl)
        {
            Log("clip probe: " + Normalise(fileUrl));
            for (int code = 66; code <= 73; code++)
            {
                Log("clip probe: " + code + " " + FieldName(code) + " (" + FieldKind(code) + ") = [" +
                    ReadClipField(fileUrl, (MetaDataType)code) + "]");
            }
            Log("clip probe: duration=[" + PropertyOf(fileUrl, FilePropertyType.Duration) + "] format=[" +
                PropertyOf(fileUrl, FilePropertyType.Format) + "] bitrate=[" +
                PropertyOf(fileUrl, FilePropertyType.Bitrate) + "]");
        }

        // Both fields in one call where MusicBee will answer that way, one at a time
        // where it will not, because a batch that answers false tells us nothing about
        // whether either value exists.
        private string ReadClipField(string fileUrl, MetaDataType field)
        {
            try
            {
                string[] results;
                if (mb.Library_GetFileTags(fileUrl, new MetaDataType[] { field }, out results) &&
                    results != null && results.Length > 0)
                {
                    return results[0];
                }
            }
            catch
            {
            }

            try
            {
                return mb.Library_GetFileTag(fileUrl, field);
            }
            catch
            {
                return null;
            }
        }

        private string PropertyOf(string fileUrl, FilePropertyType type)
        {
            try
            {
                return mb.Library_GetFileProperty(fileUrl, type) ?? "";
            }
            catch
            {
                return "";
            }
        }

        // What MusicBee calls a field number, and what sort of value it thinks it holds.
        // Logged every scan: if a MusicBee update ever renumbers its fields, this is the
        // line that shows it, rather than a wrong number of seconds cut off a file.
        private string FieldName(int code)
        {
            try
            {
                return mb.Setting_GetFieldName((MetaDataType)code) ?? "";
            }
            catch
            {
                return "";
            }
        }

        private string FieldKind(int code)
        {
            try
            {
                return mb.Setting_GetDataType((MetaDataType)code).ToString();
            }
            catch
            {
                return "";
            }
        }

        // A cut point is anything MusicBee reports that is neither blank nor zero. Blank
        // is a file that was never told to start early; a zero is the answer for a file
        // that once had a cut point and lost it, and cutting a file at 0:00 is a way of
        // deleting it.
        private static bool HasCut(string value)
        {
            if (string.IsNullOrEmpty(value) || value.Trim().Length == 0)
            {
                return false;
            }

            string text = value.Trim();
            double number;
            if (double.TryParse(text, out number) && number == 0.0)
            {
                return false;
            }

            return !text.Equals("0:00") && !text.Equals("00:00");
        }

        // The report yt-msd reads. The labels and the untouched sample are in it so the
        // desktop half can refuse to cut anything on a MusicBee whose fields have moved,
        // and so the shape of "no cut point" is visible in the same file as the cuts.
        private void WriteClipReport(List<string[]> rows, List<string[]> samples,
                                     string startLabel, string endLabel)
        {
            StringBuilder json = new StringBuilder();
            json.Append("{\n");
            json.Append("  \"plugin\": \"1.1\",\n");
            json.Append("  \"startField\": 70,\n");
            json.Append("  \"endField\": 71,\n");
            json.Append("  \"startFieldLabel\": ").Append(Quote(startLabel)).Append(",\n");
            json.Append("  \"endFieldLabel\": ").Append(Quote(endLabel)).Append(",\n");
            json.Append("  \"startFieldKind\": ").Append(Quote(FieldKind((int)StartCutField))).Append(",\n");
            json.Append("  \"endFieldKind\": ").Append(Quote(FieldKind((int)EndCutField))).Append(",\n");
            json.Append("  \"untouchedSample\": ");
            AppendRows(json, samples);
            json.Append(",\n  \"files\": ");
            AppendRows(json, rows);
            json.Append("}\n");

            try
            {
                File.WriteAllText(ClipReportPath(), json.ToString(), new UTF8Encoding(false));
            }
            catch (Exception ex)
            {
                Log("clip report could not be written: " + ex.Message);
            }
        }

        private static void AppendRows(StringBuilder json, List<string[]> rows)
        {
            if (rows.Count == 0)
            {
                json.Append("[]");
                return;
            }

            json.Append("[\n");
            for (int i = 0; i < rows.Count; i++)
            {
                json.Append("    {\"file\": ").Append(Quote(rows[i][0]))
                    .Append(", \"start\": ").Append(Quote(rows[i][1]))
                    .Append(", \"end\": ").Append(Quote(rows[i][2]))
                    .Append(", \"duration\": ").Append(Quote(rows[i][3]))
                    .Append("}");
                json.Append(i == rows.Count - 1 ? "\n  ]" : ",\n");
            }
        }

        private static string Quote(string text)
        {
            StringBuilder quoted = new StringBuilder("\"");
            foreach (char c in (text ?? ""))
            {
                if (c == '"' || c == '\\')
                {
                    quoted.Append('\\').Append(c);
                }
                else if (c == '\n')
                {
                    quoted.Append("\\n");
                }
                else if (c == '\r')
                {
                    quoted.Append("\\r");
                }
                else if (c == '\t')
                {
                    quoted.Append("\\t");
                }
                else if (c < ' ')
                {
                    quoted.Append("\\u").Append(((int)c).ToString("X4"));
                }
                else
                {
                    quoted.Append(c);
                }
            }
            return quoted.Append('"').ToString();
        }
    }
}
