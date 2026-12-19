package com.tvcast.hotspot;

import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.view.Surface;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;

final class TvReceiver implements AutoCloseable {
    interface Listener {
        void status(String message);
        void videoSize(int width, int height);
        void videoStopped();
    }

    private final ServerSocket server;
    private volatile boolean closed;
    private Socket client;

    TvReceiver(InetAddress address) throws IOException {
        server = new ServerSocket();
        try {
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(address, Wire.PORT));
        } catch (IOException error) {
            server.close();
            throw error;
        }
    }

    void listen(Surface surface, int pin, Listener listener) {
        while (!closed) {
            Socket incoming;
            try {
                incoming = server.accept();
            } catch (IOException error) {
                if (!closed) listener.status("Receiver stopped: " + error.getMessage());
                return;
            }
            try (Socket socket = incoming) {
                synchronized (this) {
                    if (closed) return;
                    client = socket;
                }
                receive(socket, surface, pin, listener);
            } catch (EOFException error) {
                if (!closed) listener.status("Casting ended. Ready to connect again.");
            } catch (IOException | RuntimeException error) {
                if (!closed) listener.status("Connection ended: " + error.getMessage());
            } finally {
                synchronized (this) { client = null; }
                if (!closed) listener.videoStopped();
            }
        }
    }

    private void receive(Socket socket, Surface surface, int pin, Listener listener) throws IOException {
        socket.setSoTimeout(5000);
        DataInputStream in = Wire.input(socket);
        DataOutputStream out = Wire.output(socket);
        int magic = in.readInt();
        int code = in.readInt();
        int mode = in.readUnsignedByte();
        if (magic != Wire.MAGIC || code != pin || (mode != Wire.CHECK && mode != Wire.VIDEO && mode != Wire.MEDIA)) {
            out.writeByte(0);
            out.flush();
            try { Thread.sleep(500); } catch (InterruptedException error) { Thread.currentThread().interrupt(); }
            return;
        }
        out.writeByte(1);
        out.flush();
        if (mode == Wire.CHECK) {
            listener.status("Connection test passed. Ready to cast.");
            return;
        }
        socket.setSoTimeout(15000);
        play(in, surface, listener, mode == Wire.VIDEO);
    }

    private void play(DataInputStream in, Surface surface, Listener listener, boolean legacy) throws IOException {
        MediaCodec decoder = null;
        AudioTrack audio = null;
        boolean audioUnavailable = false;
        MediaCodec.BufferInfo info = null;
        try {
            if (legacy) decoder = readFormat(in, surface, listener);
            while (!closed) {
                int packet = legacy ? Wire.VIDEO_FRAME : in.readUnsignedByte();
                switch (packet) {
                    case Wire.VIDEO_FORMAT:
                        if (decoder != null) {
                            decoder.release();
                            decoder = null;
                        }
                        decoder = readFormat(in, surface, listener);
                        break;
                    case Wire.VIDEO_FRAME:
                        if (decoder == null) throw new IOException("Video format was not sent.");
                        if (info == null) info = new MediaCodec.BufferInfo();
                        renderFrame(in, decoder, info);
                        break;
                    case Wire.AUDIO_FRAME:
                        byte[] pcm = Wire.readBytes(in, Wire.AUDIO_PACKET, false);
                        if (pcm.length % 4 != 0) throw new IOException("Invalid stereo audio packet.");
                        if (audioUnavailable) break;
                        try {
                            if (audio == null) audio = PlaybackAudio.startTvPlayback();
                            if (audio.write(pcm, 0, pcm.length, AudioTrack.WRITE_NON_BLOCKING) < 0) {
                                throw new IOException("TV audio output ended.");
                            }
                        } catch (IOException | RuntimeException error) {
                            audioUnavailable = true;
                            if (audio != null) {
                                audio.release();
                                audio = null;
                            }
                        }
                        break;
                    default:
                        throw new IOException("Unknown media packet.");
                }
            }
        } finally {
            if (decoder != null) decoder.release();
            if (audio != null) audio.release();
        }
    }

    private MediaCodec readFormat(DataInputStream in, Surface surface, Listener listener) throws IOException {
        int width = in.readInt();
        int height = in.readInt();
        if (width < 16 || height < 16 || width > 1920 || height > 1920) {
            throw new IOException("Unsupported video dimensions.");
        }
        byte[] first = Wire.readBytes(in, 65536, false);
        byte[] second = Wire.readBytes(in, 65536, true);
        MediaFormat format = MediaFormat.createVideoFormat("video/avc", width, height);
        format.setByteBuffer("csd-0", ByteBuffer.wrap(first));
        if (second.length > 0) format.setByteBuffer("csd-1", ByteBuffer.wrap(second));
        MediaCodec decoder = MediaCodec.createDecoderByType("video/avc");
        try {
            decoder.configure(format, surface, null, 0);
            decoder.start();
        } catch (RuntimeException error) {
            decoder.release();
            throw error;
        }
        listener.videoSize(width, height);
        return decoder;
    }

    private void renderFrame(DataInputStream in, MediaCodec decoder, MediaCodec.BufferInfo info) throws IOException {
        int size = in.readInt();
        if (size < 1 || size > Wire.LIMIT) throw new IOException("Invalid video frame size.");
        long timeUs = in.readLong();
        int index = -1;
        for (int attempt = 0; attempt < 50 && index < 0 && !closed; attempt++) {
            drain(decoder, info, 0);
            index = decoder.dequeueInputBuffer(20_000);
        }
        if (closed) return;
        if (index < 0) throw new IOException("TV decoder stopped accepting frames.");
        ByteBuffer frame = decoder.getInputBuffer(index);
        frame.clear();
        if (size > frame.remaining()) throw new IOException("Video frame is too large for the TV decoder.");
        byte[] bytes = new byte[size];
        in.readFully(bytes);
        frame.put(bytes);
        decoder.queueInputBuffer(index, 0, size, timeUs, 0);
        drain(decoder, info, 5000);
    }

    private void drain(MediaCodec decoder, MediaCodec.BufferInfo info, long timeoutUs) {
        int frame = decoder.dequeueOutputBuffer(info, timeoutUs);
        while (frame != MediaCodec.INFO_TRY_AGAIN_LATER && !closed) {
            if (frame >= 0) decoder.releaseOutputBuffer(frame, info.size > 0);
            frame = decoder.dequeueOutputBuffer(info, 0);
        }
    }

    @Override public synchronized void close() {
        closed = true;
        try { server.close(); } catch (IOException ignored) {}
        if (client != null) {
            try { client.close(); } catch (IOException ignored) {}
        }
    }
}
