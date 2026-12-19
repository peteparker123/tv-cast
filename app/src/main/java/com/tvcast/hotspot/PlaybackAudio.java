package com.tvcast.hotspot;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.projection.MediaProjection;

import java.io.DataOutputStream;
import java.io.IOException;
import java.util.concurrent.locks.LockSupport;

final class PlaybackAudio {
    interface ActiveSession { boolean isActive(); }

    // Android 10 and later. This records app playback through the projection, without a mic source.
    static void send(MediaProjection projection, DataOutputStream out, ActiveSession session) throws IOException {
        AudioPlaybackCaptureConfiguration capture = new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build();
        int min = AudioRecord.getMinBufferSize(Wire.AUDIO_RATE, AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) throw new IOException("Stereo playback capture is unavailable.");
        AudioRecord record = new AudioRecord.Builder().setAudioPlaybackCaptureConfig(capture)
                .setAudioFormat(pcm(AudioFormat.CHANNEL_IN_STEREO))
                .setBufferSizeInBytes(Math.max(min, Wire.AUDIO_PACKET * 4)).build();
        try {
            record.startRecording();
            byte[] bytes = new byte[Wire.AUDIO_PACKET];
            while (session.isActive()) {
                int size = record.read(bytes, 0, bytes.length, AudioRecord.READ_NON_BLOCKING);
                if (size < 0) throw new IOException("Android stopped playback capture.");
                if (size == 0) {
                    LockSupport.parkNanos(5_000_000);
                    continue;
                }
                synchronized (out) {
                    out.writeByte(Wire.AUDIO_FRAME);
                    out.writeInt(size);
                    out.write(bytes, 0, size);
                    out.flush();
                }
            }
        } finally {
            record.release();
        }
    }

    static AudioTrack startTvPlayback() throws IOException {
        int min = AudioTrack.getMinBufferSize(Wire.AUDIO_RATE, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) throw new IOException("TV stereo playback is unavailable.");
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setAudioFormat(pcm(AudioFormat.CHANNEL_OUT_STEREO))
                .setBufferSizeInBytes(Math.max(min, Wire.AUDIO_PACKET * 4))
                .setTransferMode(AudioTrack.MODE_STREAM).build();
        try {
            track.play();
            return track;
        } catch (RuntimeException error) {
            track.release();
            throw error;
        }
    }

    private static AudioFormat pcm(int mask) {
        return new AudioFormat.Builder().setSampleRate(Wire.AUDIO_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(mask).build();
    }

    private PlaybackAudio() {}
}
