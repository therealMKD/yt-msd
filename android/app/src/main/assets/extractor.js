// extractor.js - the phone's YouTube request logic, in one replaceable file.
//
// This file is the phone's answer to the desktop's external yt-dlp. The endpoints, the client headers,
// the InnerTube key, and the field paths a title and a stream URL are read out of all live here. When
// YouTube rotates its internal API, this is the only thing that changes: a new copy of this file dropped
// into the app's external `youtube/` folder with `adb push`, and the app rebuilds nothing.
//
// Kotlin gives the script one tool: `bridge.post(url, method, headersJson, body)` returns the response
// as a string. The script returns JSON strings Kotlin can parse: ytSearch -> an array of
// {id,title,channel,duration}; ytResolve -> {url,headers:{...}}.

// The InnerTube door. The key and the client are the volatile part - a rotation edits these lines.
// The web client (client name 1) is the door that answers: its version is a date (2.YYYYMMDD) YouTube
// refreshes on the web page, so it needs no per-app build number and no special user agent. It rate
// limits hard if hammered from one address, so this is for occasional human searches, not a loop.
// When InnerTube answers 400 "Precondition check failed", bump clientVersion below to the newest date.
var INNERTUBE = "https://www.youtube.com/youtubei/v1";
var KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8";
var CLIENT = {
  clientName: "WEB",
  clientVersion: "2.20251130",
  hl: "en",
  gl: "US",
};
var USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
  "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

function context() { return { context: { client: CLIENT } }; }
function headersJson() {
  return JSON.stringify({
    "Content-Type": "application/json",
    "User-Agent": USER_AGENT,
    "X-YouTube-Client-Name": "1",
    "X-YouTube-Client-Version": CLIENT.clientVersion,
  });
}

function post(endpoint, body) {
  var url = INNERTUBE + "/" + endpoint + "?key=" + KEY + "&alt=json";
  var answer = bridge.post(url, "POST", headersJson(), JSON.stringify(body));
  return JSON.parse(answer);
}

// The minute:second text of a length badge -> whole seconds.
function badgeSeconds(text) {
  if (!text) return 0;
  var parts = String(text).split(":").map(function (n) { return parseInt(n, 10) || 0; });
  var total = 0;
  for (var i = 0; i < parts.length; i++) total = total * 60 + parts[i];
  return total;
}

function runText(obj) {
  if (!obj) return "";
  if (obj.simpleText) return obj.simpleText;
  if (obj.runs && obj.runs[0] && obj.runs[0].text) return obj.runs[0].text;
  return "";
}

function firstRunDeep(obj) {
  // Walk for the first `.runs[0].text` / `.simpleText` under a node - the new lockup shapes hide the
  // words under more layers than the classic renderers did.
  if (!obj || typeof obj !== "object") return "";
  if (obj.simpleText) return obj.simpleText;
  if (obj.content && typeof obj.content === "string") return obj.content;
  if (obj.runs && obj.runs[0] && obj.runs[0].text) return obj.runs[0].text;
  for (var k in obj) {
    var found = firstRunDeep(obj[k]);
    if (found) return found;
  }
  return "";
}

// Collect every video a search answer carries. Both the classic `videoRenderer` and the newer
// `lockupViewModel` shapes are read; a shape neither knows is simply skipped.
function collectVideos(node, out) {
  if (!node || typeof node !== "object") return;
  if (Array.isArray(node)) { node.forEach(function (n) { collectVideos(n, out); }); return; }

  var id = node.videoId || node.contentId;
  if (id && !seen[id]) {
    var title = runText(node.title) || firstRunDeep(node.title) || firstRunDeep(node.headline);
    var channel = runText(node.ownerText) || runText(node.longBylineText) ||
      runText(node.author) || runText(node.owner) || firstRunDeep(node.ownerText) ||
      firstRunDeep(node.metadata);
    var duration = 0;
    if (node.lengthText) duration = badgeSeconds(runText(node.lengthText));
    if (!duration && node.lengthSeconds) duration = parseInt(node.lengthSeconds, 10) || 0;
    if (!duration) {
      // A lockup hides its length in an overlay badge; take the first length-shaped string found deep.
      var badge = firstRunDeep(node.overlays || node.badge || node.accessibility);
      if (badge && /\d+:\d+/.test(badge)) duration = badgeSeconds(badge);
    }
    if (title) {
      seen[id] = true;
      out.push({ id: id, title: title, channel: channel || "", duration: duration });
    }
  }
  for (var key in node) { if (key !== "videoId") collectVideos(node[key], out); }
}

var seen = {};
function ytSearch(query) {
  seen = {};
  var body = context();
  body.query = query;
  var answer = post("search", body);
  var out = [];
  collectVideos(answer, out);
  return JSON.stringify(out.slice(0, 25));
}

function ytResolve(videoId) {
  var body = context();
  body.videoId = videoId;
  var answer = post("player", body);
  var formats = (answer && answer.streamingData && answer.streamingData.adaptiveFormats) || [];
  var best = null, bestBitrate = -1;
  for (var i = 0; i < formats.length; i++) {
    var f = formats[i];
    if (!f.url || !f.mimeType || f.mimeType.indexOf("audio") < 0) continue;
    var bit = parseInt(f.bitrate, 10) || 0;
    if (bit > bestBitrate) { bestBitrate = bit; best = f; }
  }
  // A plain progressive audio url is the fallback when the phone is given no adaptive audio.
  if (!best && answer.streamingData && answer.streamingData.formats && answer.streamingData.formats[0])
    best = answer.streamingData.formats[0];
  if (!best || !best.url) {
    // No audio: return an object with no url, which Kotlin reads as "no stream", not a failure.
    return JSON.stringify({});
  }
  return JSON.stringify({ url: best.url, headers: { "User-Agent": USER_AGENT } });
}
