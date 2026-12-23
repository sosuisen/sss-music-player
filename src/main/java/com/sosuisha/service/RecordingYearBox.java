package com.sosuisha.service;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;

/**
 * The 3GPP recording year box ({@code moov/udta/yrrc}) of an mp4 file.
 * JAAD 0.9.4 throws a ClassCastException for a file that has this box and
 * iTunes tags. See ADR 005.
 */
final class RecordingYearBox {
    // A box starts with its size (4 bytes) and its type (4 bytes).
    private static final int HEADER_SIZE = 8;
    // The size 1 means that the real size (8 bytes) follows the type.
    private static final int LARGE_HEADER_SIZE = 16;

    private record Box(long start, long contentStart, long end) {
    }

    private final long typePosition;

    private RecordingYearBox(long typePosition) {
        this.typePosition = typePosition;
    }

    static Optional<RecordingYearBox> findIn(Path mp4) throws IOException {
        try (var channel = FileChannel.open(mp4, StandardOpenOption.READ)) {
            var parent = Optional.of(new Box(0, 0, channel.size()));
            for (var type : new String[] {"moov", "udta", "yrrc"}) {
                if (parent.isEmpty()) { return Optional.empty(); }
                parent = findChild(channel, parent.get(), type);
            }
            return parent.map(year -> new RecordingYearBox(year.start() + 4));
        }
    }

    // Readers skip a box of the type "free". The size of the file and the
    // positions of the audio data stay the same.
    void hideIn(Path mp4) throws IOException {
        try (var channel = FileChannel.open(mp4, StandardOpenOption.WRITE)) {
            channel.write(
                ByteBuffer.wrap("free".getBytes(StandardCharsets.ISO_8859_1)), typePosition
            );
        }
    }

    private static Optional<Box> findChild(FileChannel channel, Box parent, String type)
        throws IOException {
        var start = parent.contentStart();
        while (parent.end() - start >= HEADER_SIZE) {
            var header = read(channel, start, HEADER_SIZE);
            var size = Integer.toUnsignedLong(header.getInt());
            var headerSize = HEADER_SIZE;
            if (size == 1 && parent.end() - start >= LARGE_HEADER_SIZE) {
                size = read(channel, start + HEADER_SIZE, Long.BYTES).getLong();
                headerSize = LARGE_HEADER_SIZE;
            } else if (size == 0) {
                // The size 0 means that the box goes on to the end.
                size = parent.end() - start;
            }
            if (size < headerSize || size > parent.end() - start) { return Optional.empty(); }
            if (StandardCharsets.ISO_8859_1.decode(header).toString().equals(type)) {
                return Optional.of(new Box(start, start + headerSize, start + size));
            }
            start += size;
        }
        return Optional.empty();
    }

    private static ByteBuffer read(FileChannel channel, long position, int length)
        throws IOException {
        var buffer = ByteBuffer.allocate(length);
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, position + buffer.position()) < 0) {
                throw new EOFException("The file ended while a box was read");
            }
        }
        return buffer.flip();
    }
}
