package com.spotify.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

public class Player extends Service {
    private static final String CHANNEL = "playback";
    private static final int NOTIFICATION = 1;
    private static final long TRACK_MS = 180_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaSession session;
    private String artist;
    private String album;
    private long everyMs;
    private int track;

    private final Runnable next = new Runnable() {
        @Override
        public void run() {
            track++;
            publish();
            handler.postDelayed(this, everyMs);
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        getSystemService(NotificationManager.class)
            .createNotificationChannel(new NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTIFICATION, new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("Music stub").build());
        artist = extra(intent, "artist", "Test Artist");
        album = extra(intent, "album", "Test Album");
        everyMs = (intent != null ? intent.getIntExtra("every", 180) : 180) * 1000L;
        if (session == null) {
            session = new MediaSession(this, "stub");
            session.setActive(true);
        }
        handler.removeCallbacks(next);
        track = 1;
        publish();
        handler.postDelayed(next, everyMs);
        return START_STICKY;
    }

    private static String extra(Intent intent, String key, String fallback) {
        String value = intent != null ? intent.getStringExtra(key) : null;
        return value != null ? value : fallback;
    }

    private void publish() {
        session.setMetadata(new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Track " + track)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, album)
            .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, artist + "/" + track)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, TRACK_MS)
            .build());
        session.setPlaybackState(new PlaybackState.Builder()
            .setState(PlaybackState.STATE_PLAYING, 0, 1f, SystemClock.elapsedRealtime())
            .build());
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(next);
        if (session != null) session.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
