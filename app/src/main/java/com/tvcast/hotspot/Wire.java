package com.tvcast.hotspot;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;

final class Wire {
    static final int PORT = 37124;
    static final int LIMIT = 2 * 1024 * 1024;
    static final int CHECK = 1;
    static final int VIDEO = 2;
    static final int MEDIA = 3;
    static final int VIDEO_FORMAT = 1;
    static final int VIDEO_FRAME = 2;
    static final int AUDIO_FRAME = 3;
    static final int AUDIO_RATE = 48_000;
    static final int AUDIO_PACKET = 3840;
    static final int MAGIC = 0x48544331;

    static DataInputStream input(Socket socket) throws IOException {
        return new DataInputStream(new BufferedInputStream(socket.getInputStream()));
    }

    static DataOutputStream output(Socket socket) throws IOException {
        return new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
    }

    static DataOutputStream connect(Socket socket, InetAddress address, int pin, int mode)
            throws IOException {
        socket.connect(new InetSocketAddress(address, PORT), 5000);
        socket.setTcpNoDelay(true);
        socket.setSoTimeout(5000);
        DataOutputStream out = output(socket);
        out.writeInt(MAGIC);
        out.writeInt(pin);
        out.writeByte(mode);
        out.flush();
        if (socket.getInputStream().read() != 1) {
            throw new IOException("TV rejected the pairing code or connection.");
        }
        return out;
    }

    static InetAddress ipv4(String value) throws IOException {
        String[] parts = value.trim().split("\\.", -1);
        if (parts.length != 4) throw new IOException("Enter the IPv4 address shown on the TV.");
        byte[] bytes = new byte[4];
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].matches("[0-9]{1,3}") || Integer.parseInt(parts[i]) > 255) {
                throw new IOException("Enter the IPv4 address shown on the TV.");
            }
            bytes[i] = (byte) Integer.parseInt(parts[i]);
        }
        InetAddress address = InetAddress.getByAddress(bytes);
        if (!address.isSiteLocalAddress() && !address.isLinkLocalAddress()) {
            throw new IOException("Enter a local IPv4 address from the TV.");
        }
        return address;
    }

    static byte[] readBytes(DataInputStream input, int max, boolean allowEmpty) throws IOException {
        int size = input.readInt();
        if (size < (allowEmpty ? 0 : 1) || size > max) throw new IOException("Invalid video packet.");
        byte[] bytes = new byte[size];
        input.readFully(bytes);
        return bytes;
    }

    private Wire() {}
}
