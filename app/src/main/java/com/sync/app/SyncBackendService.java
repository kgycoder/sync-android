package com.sync.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.core.app.NotificationCompat;
import androidx.media.app.NotificationCompat.MediaStyle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SyncBackendService extends Service {

    public static final String CHANNEL_ID = "sync_music";
    public static final int NOTIF_ID = 1001;

    // Notification action intents
    public static final String ACTION_PREV = "com.sync.app.PREV";
    public static final String ACTION_PLAY_PAUSE = "com.sync.app.PLAY_PAUSE";
    public static final String ACTION_NEXT = "com.sync.app.NEXT";

    private final IBinder binder = new LocalBinder();
    private MessageCallback messageCallback;
    private ExecutorService executor;
    private MediaSessionCompat mediaSession;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private NotificationManager notificationManager;

    // Current track state
    private String currentTitle = "";
    private String currentChannel = "";
    private String currentThumbUrl = "";
    private boolean isPlaying = false;

    public interface MessageCallback {
        void onMessage(String jsonStr);
    }

    public class LocalBinder extends Binder {
        public SyncBackendService getService() { return SyncBackendService.this; }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        executor = Executors.newCachedThreadPool();
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        setupMediaSession();
    }

    private void setupMediaSession() {
        mediaSession = new MediaSessionCompat(this, "SyncSession");
        mediaSession.setActive(true);

        mediaSession.setCallback(new MediaSessionCompat.Callback() {
            @Override public void onPlay() { sendCommand("mediaPlay"); }
            @Override public void onPause() { sendCommand("mediaPause"); }
            @Override public void onSkipToNext() { sendCommand("mediaNext"); }
            @Override public void onSkipToPrevious() { sendCommand("mediaPrev"); }
            @Override public void onStop() { sendCommand("mediaPause"); }
            @Override public void onSeekTo(long pos) { sendSeek(pos); }
        });

        PlaybackStateCompat state = new PlaybackStateCompat.Builder()
                .setActions(PlaybackStateCompat.ACTION_PLAY |
                        PlaybackStateCompat.ACTION_PAUSE |
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT |
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS |
                        PlaybackStateCompat.ACTION_SEEK_TO)
                .setState(PlaybackStateCompat.STATE_NONE, 0, 1f)
                .build();
        mediaSession.setPlaybackState(state);
    }

    private void sendCommand(String type) {
        if (messageCallback == null) return;
        try {
            JSONObject msg = new JSONObject();
            msg.put("type", "mediaCommand");
            msg.put("command", type);
            messageCallback.onMessage(msg.toString());
        } catch (Exception e) { e.printStackTrace(); }
    }

    private void sendSeek(long ms) {
        if (messageCallback == null) return;
        try {
            JSONObject msg = new JSONObject();
            msg.put("type", "mediaCommand");
            msg.put("command", "mediaSeek");
            msg.put("position", ms / 1000.0);
            messageCallback.onMessage(msg.toString());
        } catch (Exception e) { e.printStackTrace(); }
    }

    public void setMessageCallback(MessageCallback cb) {
        this.messageCallback = cb;
    }

    public void handleMessage(JSONObject msg) {
        String type = msg.optString("type");
        executor.execute(() -> {
            try {
                switch (type) {
                    case "search":
                        doSearch(msg.optString("query"), msg.optString("id"));
                        break;
                    case "suggest":
                        doSuggest(msg.optString("query"), msg.optString("id"));
                        break;
                    case "fetchLyrics":
                        doFetchLyrics(
                                msg.optString("title"),
                                msg.optString("channel"),
                                msg.optDouble("duration", 0),
                                msg.optString("id")
                        );
                        break;
                    case "playerState":
                        handlePlayerState(msg);
                        break;
                }
            } catch (Exception e) { e.printStackTrace(); }
        });
    }

    private void handlePlayerState(JSONObject msg) {
        try {
            isPlaying = msg.optBoolean("playing", false);
            currentTitle = msg.optString("title", currentTitle);
            currentChannel = msg.optString("channel", currentChannel);
            currentThumbUrl = msg.optString("thumb", currentThumbUrl);
            long position = (long)(msg.optDouble("position", 0) * 1000);
            long duration = (long)(msg.optDouble("duration", 0) * 1000);

            updateMediaSession(position, duration);
            updateNotification(null);
        } catch (Exception e) { e.printStackTrace(); }
    }

    public void updateNotificationTitle(String title) {
        String[] parts = title.split(" - ", 2);
        if (parts.length >= 1) currentTitle = parts[0].trim();
        if (parts.length >= 2) currentChannel = parts[1].trim();
        updateNotification(null);
    }

    private void updateMediaSession(long posMs, long durMs) {
        mediaSession.setMetadata(new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTitle)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, currentChannel)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durMs)
                .build());

        int state = isPlaying
                ? PlaybackStateCompat.STATE_PLAYING
                : PlaybackStateCompat.STATE_PAUSED;

        mediaSession.setPlaybackState(new PlaybackStateCompat.Builder()
                .setState(state, posMs, 1f)
                .setActions(PlaybackStateCompat.ACTION_PLAY |
                        PlaybackStateCompat.ACTION_PAUSE |
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT |
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS |
                        PlaybackStateCompat.ACTION_SEEK_TO)
                .build());
    }

    private void updateNotification(Bitmap art) {
        if (currentTitle.isEmpty()) return;

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent prevPi = actionPendingIntent(ACTION_PREV, 0);
        PendingIntent playPi = actionPendingIntent(ACTION_PLAY_PAUSE, 1);
        PendingIntent nextPi = actionPendingIntent(ACTION_NEXT, 2);

        int playIcon = isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play;

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(currentTitle)
                .setContentText(currentChannel)
                .setContentIntent(openPi)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(android.R.drawable.ic_media_previous, "이전", prevPi)
                .addAction(playIcon, isPlaying ? "일시정지" : "재생", playPi)
                .addAction(android.R.drawable.ic_media_next, "다음", nextPi)
                .setStyle(new MediaStyle()
                        .setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));

        if (art != null) builder.setLargeIcon(art);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setColorized(true);
        }

        Notification notification = builder.build();
        startForeground(NOTIF_ID, notification);
    }

    private PendingIntent actionPendingIntent(String action, int requestCode) {
        Intent intent = new Intent(this, MediaActionReceiver.class);
        intent.setAction(action);
        return PendingIntent.getBroadcast(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    // ─── YouTube Search ───────────────────────────────────────
    private void doSearch(String query, String callbackId) throws Exception {
        String musicQuery = query + " official audio OR music video OR mv OR lyrics";
        String keyStr = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8";
        String url = "https://www.youtube.com/youtubei/v1/search?key=" + keyStr + "&prettyPrint=false";

        String body = "{\"context\":{\"client\":{\"clientName\":\"WEB\",\"clientVersion\":\"2.20240101.00.00\",\"hl\":\"ko\",\"gl\":\"KR\"}}," +
                "\"query\":\"" + escapeJson(musicQuery) + "\",\"params\":\"EgIQAQ%3D%3D\"}";

        String response = httpPost(url, body, new String[][]{
                {"Content-Type", "application/json"},
                {"X-YouTube-Client-Name", "1"},
                {"X-YouTube-Client-Version", "2.20240101.00.00"},
                {"Origin", "https://www.youtube.com"},
                {"Referer", "https://www.youtube.com/"}
        });

        JSONArray tracks = parseSearchResults(response);
        JSONObject result = new JSONObject();
        result.put("type", "searchResult");
        result.put("id", callbackId);
        result.put("success", true);
        result.put("tracks", tracks);
        sendResult(result.toString());
    }

    private JSONArray parseSearchResults(String json) {
        JSONArray list = new JSONArray();
        try {
            JSONObject doc = new JSONObject(json);
            JSONArray sections = doc
                    .getJSONObject("contents")
                    .getJSONObject("twoColumnSearchResultsRenderer")
                    .getJSONObject("primaryContents")
                    .getJSONObject("sectionListRenderer")
                    .getJSONArray("contents");

            for (int i = 0; i < sections.length(); i++) {
                JSONObject sec = sections.getJSONObject(i);
                if (!sec.has("itemSectionRenderer")) continue;
                JSONArray items = sec.getJSONObject("itemSectionRenderer").getJSONArray("contents");
                for (int j = 0; j < items.length(); j++) {
                    JSONObject item = items.getJSONObject(j);
                    if (!item.has("videoRenderer")) continue;
                    JSONObject vr = item.getJSONObject("videoRenderer");
                    if (!vr.has("videoId")) continue;
                    String id = vr.getString("videoId");
                    String title = vr.getJSONObject("title")
                            .getJSONArray("runs").getJSONObject(0).getString("text");
                    String ch = "";
                    if (vr.has("ownerText"))
                        ch = vr.getJSONObject("ownerText").getJSONArray("runs").getJSONObject(0).getString("text");
                    else if (vr.has("shortBylineText"))
                        ch = vr.getJSONObject("shortBylineText").getJSONArray("runs").getJSONObject(0).getString("text");
                    int dur = 0;
                    if (vr.has("lengthText") && vr.getJSONObject("lengthText").has("simpleText"))
                        dur = parseDur(vr.getJSONObject("lengthText").getString("simpleText"));
                    if (!isMusicVideo(title, ch)) continue;

                    JSONObject track = new JSONObject();
                    track.put("id", id);
                    track.put("title", title);
                    track.put("channel", ch);
                    track.put("dur", dur);
                    track.put("thumb", "https://i.ytimg.com/vi/" + id + "/mqdefault.jpg");
                    list.put(track);
                    if (list.length() >= 20) break;
                }
                if (list.length() >= 20) break;
            }
        } catch (Exception e) { e.printStackTrace(); }
        return list;
    }

    private boolean isMusicVideo(String title, String ch) {
        String tl = title.toLowerCase(), cl = ch.toLowerCase();
        return cl.contains("vevo") || cl.contains("topic") || cl.contains("music") ||
                cl.contains("official") || cl.contains("records") ||
                tl.contains("official") || tl.contains("mv") || tl.contains("m/v") ||
                tl.contains("music video") || tl.contains("audio") ||
                tl.contains("lyrics") || tl.contains("lyric") || tl.contains("live");
    }

    private int parseDur(String s) {
        if (s == null || s.isEmpty()) return 0;
        String[] p = s.split(":");
        try {
            if (p.length == 3) return Integer.parseInt(p[0]) * 3600 + Integer.parseInt(p[1]) * 60 + Integer.parseInt(p[2]);
            if (p.length == 2) return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
        } catch (Exception ignored) {}
        return 0;
    }

    // ─── Suggest ──────────────────────────────────────────────
    private void doSuggest(String query, String callbackId) throws Exception {
        String url = "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=" +
                URLEncoder.encode(query, "UTF-8") + "&hl=ko";
        String response = httpGet(url, null);
        JSONObject result = new JSONObject();
        result.put("type", "suggestResult");
        result.put("id", callbackId);
        result.put("success", true);
        JSONArray suggestions = new JSONArray();
        try {
            // Response is a JSON array: ["query", ["s1","s2",...], ...]
            // Use raw parsing
            int start = response.indexOf('[', response.indexOf('[') + 1);
            int end = response.indexOf(']', start);
            if (start >= 0 && end > start) {
                String inner = response.substring(start + 1, end);
                for (String s : inner.split(",")) {
                    String clean = s.trim().replace("\"", "");
                    if (!clean.isEmpty()) suggestions.put(clean);
                    if (suggestions.length() >= 8) break;
                }
            }
        } catch (Exception ignored) {}
        result.put("suggestions", suggestions);
        sendResult(result.toString());
    }

    // ─── Lyrics ───────────────────────────────────────────────
    private void doFetchLyrics(String title, String channel, double duration, String callbackId) throws Exception {
        // Try lrclib first
        JSONArray lines = tryLrclib(title, channel, duration);
        if (lines == null) lines = tryNetEase(title, channel, duration);

        JSONObject result = new JSONObject();
        result.put("type", "lyricsResult");
        result.put("id", callbackId);
        if (lines != null && lines.length() > 0) {
            result.put("success", true);
            result.put("lines", lines);
        } else {
            result.put("success", false);
            result.put("lines", new JSONArray());
        }
        sendResult(result.toString());
    }

    private JSONArray tryLrclib(String rawTitle, String channel, double ytDuration) {
        try {
            String cleanTitle = cleanTitle(rawTitle);
            String cleanArtist = cleanArtist(channel);

            String response = httpGet("https://lrclib.net/api/search?q=" +
                    URLEncoder.encode(cleanTitle + " " + cleanArtist, "UTF-8"), null);

            JSONArray results = new JSONArray(response);
            if (results.length() == 0) {
                response = httpGet("https://lrclib.net/api/search?q=" +
                        URLEncoder.encode(cleanTitle, "UTF-8"), null);
                results = new JSONArray(response);
            }

            String bestLrc = null;
            double bestScore = -999;
            for (int i = 0; i < results.length(); i++) {
                JSONObject item = results.getJSONObject(i);
                if (!item.has("syncedLyrics")) continue;
                String lrc = item.optString("syncedLyrics");
                if (lrc == null || lrc.isEmpty()) continue;
                double lrcDur = getLrcLastTimestamp(lrc);
                if (lrcDur <= 0) lrcDur = item.optDouble("duration", 0);
                double score = 0;
                if (ytDuration > 0 && lrcDur > 0) {
                    double diff = Math.abs(lrcDur - ytDuration);
                    if (diff <= 3) score += 50;
                    else if (diff <= 10) score += 35;
                    else if (diff <= 30) score += 15;
                    else if (diff > 60) score -= 25;
                }
                score += titleSimilarity(cleanTitle, item.optString("trackName", "")) * 30;
                score += titleSimilarity(cleanArtist, item.optString("artistName", "")) * 20;
                if (score > bestScore) { bestScore = score; bestLrc = lrc; }
            }
            return bestLrc != null ? parseLrc(bestLrc) : null;
        } catch (Exception e) { return null; }
    }

    private JSONArray tryNetEase(String rawTitle, String channel, double ytDuration) {
        try {
            String cleanTitle = cleanTitle(rawTitle);
            String cleanArtist = cleanArtist(channel);
            String query = cleanTitle + " " + cleanArtist;

            String url = "https://music.163.com/api/search/get?s=" +
                    URLEncoder.encode(query, "UTF-8") + "&type=1&limit=10";

            String response = httpGet(url, new String[][]{
                    {"Referer", "https://music.163.com"},
                    {"Cookie", "appver=8.0.0"}
            });

            JSONObject doc = new JSONObject(response);
            JSONArray songs = doc.getJSONObject("result").getJSONArray("songs");

            long bestId = -1;
            double bestScore = 40;
            for (int i = 0; i < songs.length(); i++) {
                JSONObject song = songs.getJSONObject(i);
                long songId = song.getLong("id");
                String songTitle = song.optString("name", "");
                double duration = song.optDouble("duration", 0) / 1000.0;

                double score = titleSimilarity(cleanTitle, songTitle) * 40;
                if (ytDuration > 0 && duration > 0) {
                    double diff = Math.abs(duration - ytDuration);
                    if (diff <= 3) score += 30;
                    else if (diff <= 10) score += 18;
                    else if (diff > 30) score -= 15;
                }
                if (score > bestScore) { bestScore = score; bestId = songId; }
            }

            if (bestId < 0) return null;

            String lrcUrl = "https://music.163.com/api/song/lyric?id=" + bestId + "&lv=1&kv=1&tv=-1";
            String lrcResp = httpGet(lrcUrl, new String[][]{
                    {"Referer", "https://music.163.com"},
                    {"Cookie", "appver=8.0.0"}
            });
            JSONObject lrcDoc = new JSONObject(lrcResp);
            String lrcText = null;
            if (lrcDoc.has("klyric")) lrcText = lrcDoc.getJSONObject("klyric").optString("lyric");
            if (lrcText == null || lrcText.isEmpty())
                if (lrcDoc.has("lrc")) lrcText = lrcDoc.getJSONObject("lrc").optString("lyric");
            return (lrcText != null && !lrcText.isEmpty()) ? parseLrc(lrcText) : null;
        } catch (Exception e) { return null; }
    }

    private double getLrcLastTimestamp(String lrc) {
        double last = 0;
        for (String line : lrc.split("\n")) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("^\\[(\\d+):(\\d+)\\.(\\d+)\\]")
                    .matcher(line.trim());
            if (!m.find()) continue;
            double t = Integer.parseInt(m.group(1)) * 60.0 + Integer.parseInt(m.group(2))
                    + Integer.parseInt(m.group(3).length() >= 3 ? m.group(3).substring(0, 3) : m.group(3)) / 1000.0;
            if (t > last) last = t;
        }
        return last;
    }

    private JSONArray parseLrc(String lrc) throws Exception {
        java.util.ArrayList<double[]> timestamps = new java.util.ArrayList<>();
        java.util.ArrayList<String> texts = new java.util.ArrayList<>();

        for (String line : lrc.split("\n")) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("^\\[(\\d+):(\\d+)\\.(\\d+)\\](.*)")
                    .matcher(line.trim());
            if (!m.find()) continue;
            String text = m.group(4).trim();
            if (text.isEmpty()) continue;
            double t = Integer.parseInt(m.group(1)) * 60.0 + Integer.parseInt(m.group(2))
                    + Integer.parseInt(m.group(3).length() >= 3 ? m.group(3).substring(0, 3) : m.group(3)) / 1000.0;
            timestamps.add(new double[]{t});
            texts.add(text);
        }

        JSONArray result = new JSONArray();
        for (int i = 0; i < timestamps.size(); i++) {
            double start = timestamps.get(i)[0];
            double end = i + 1 < timestamps.size() ? timestamps.get(i + 1)[0] : start + 5.0;
            JSONObject obj = new JSONObject();
            obj.put("start", start);
            obj.put("end", end);
            obj.put("text", texts.get(i));
            result.put(obj);
        }
        return result;
    }

    private double titleSimilarity(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return 0;
        a = a.toLowerCase(); b = b.toLowerCase();
        if (a.equals(b)) return 1.0;
        if (b.contains(a) || a.contains(b)) return 0.85;
        return 0.2;
    }

    private String cleanTitle(String t) {
        t = t.replaceAll("(?i)\\((?:official|mv|m/v|music\\s*video|audio|lyric|live|hd|4k)[^)]*\\)", "").trim();
        t = t.replaceAll("(?i)\\[(?:official|mv|m/v|music\\s*video|audio|lyric|live|hd|4k)[^\\]]*\\]", "").trim();
        t = t.replaceAll("(?i)\\s*[-|]\\s*(?:official|mv|m/v|music\\s*video|audio|lyric|live).*$", "").trim();
        return t.replaceAll("\\s{2,}", " ").trim();
    }

    private String cleanArtist(String c) {
        c = c.replaceAll("(?i)\\s*-\\s*Topic\\s*$", "").trim();
        c = c.replaceAll("(?i)VEVO$", "").trim();
        c = c.replaceAll("(?i)\\s*(?:Records|Music|Official|Entertainment)\\s*$", "").trim();
        return c.replaceAll("\\s{2,}", " ").trim();
    }

    // ─── HTTP helpers ─────────────────────────────────────────
    private String httpGet(String urlStr, String[][] headers) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        if (headers != null) for (String[] h : headers) conn.setRequestProperty(h[0], h[1]);
        try (InputStream is = conn.getInputStream()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private String httpPost(String urlStr, String body, String[][] headers) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(15000);
        if (headers != null) for (String[] h : headers) conn.setRequestProperty(h[0], h[1]);
        conn.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        try (InputStream is = conn.getInputStream()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    private void sendResult(String jsonStr) {
        if (messageCallback != null) messageCallback.onMessage(jsonStr);
    }

    @Override
    public IBinder onBind(Intent intent) { return binder; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (mediaSession != null) { mediaSession.setActive(false); mediaSession.release(); }
        if (executor != null) executor.shutdownNow();
        super.onDestroy();
    }
}
