package org.fuin.porelo.telemetry;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.jspecify.annotations.Nullable;

/**
 * Finds single fields of a protobuf message, which is all an answer needs; the generated classes
 * and their runtime would be the largest part of the library.
 */
final class Protobuf {

    private static final int VARINT = 0;

    private static final int FIXED64 = 1;

    private static final int BYTES = 2;

    private static final int FIXED32 = 5;

    private Protobuf() {}

    /** A field of bytes, a text or a message; null when it is missing or this is no protobuf. */
    static byte @Nullable [] bytes(final byte[] message, final int field) {
        final ByteBuffer value = find(message, field, BYTES);
        if (value == null) {
            return null;
        }
        final byte[] found = new byte[value.remaining()];
        value.get(found);
        return found;
    }

    /** A whole number; 0 when it is missing or this is no protobuf. */
    static long number(final byte[] message, final int field) {
        final ByteBuffer value = find(message, field, VARINT);
        return value == null ? 0 : varint(value);
    }

    /** Whether it can be read as protobuf to its end. */
    static boolean whole(final byte[] message) {
        final ByteBuffer rest = ByteBuffer.wrap(message).order(ByteOrder.LITTLE_ENDIAN);
        try {
            while (rest.hasRemaining()) {
                final int kind = (int) (varint(rest) & 7);
                if (kind == BYTES) {
                    final ByteBuffer ahead = rest.duplicate();
                    final long length = varint(ahead);
                    if (length < 0 || length > ahead.remaining()) {
                        return false;
                    }
                }
                if (value(rest, kind) == null) {
                    return false;
                }
            }
            return true;
        } catch (final BufferUnderflowException ex) {
            return false;
        }
    }

    /** The first field of this number and kind, at its value. */
    private static @Nullable ByteBuffer find(
            final byte[] message, final int field, final int kind) {
        final ByteBuffer rest = ByteBuffer.wrap(message).order(ByteOrder.LITTLE_ENDIAN);
        try {
            while (rest.hasRemaining()) {
                final long tag = varint(rest);
                final int found = (int) (tag & 7);
                final ByteBuffer value = value(rest, found);
                if (value == null) {
                    return null;
                }
                if (tag >>> 3 == field && found == kind) {
                    return value;
                }
            }
        } catch (final BufferUnderflowException ex) {
            // It ends within a field, so it is no protobuf.
        }
        return null;
    }

    /** Takes one value off, or gives null for a kind that is none. */
    private static @Nullable ByteBuffer value(final ByteBuffer rest, final int kind) {
        final int start = rest.position();
        switch (kind) {
            case VARINT -> varint(rest);
            case FIXED64 -> rest.getLong();
            case FIXED32 -> rest.getInt();
            case BYTES -> {
                final long length = varint(rest);
                // A long answer is read only in part, so a value may end early.
                final int there = (int) Math.min(rest.remaining(), length < 0 ? 0 : length);
                final ByteBuffer value = rest.slice(rest.position(), there);
                rest.position(rest.position() + there);
                return value;
            }
            default -> {
                return null;
            }
        }
        return rest.slice(start, rest.position() - start);
    }

    private static long varint(final ByteBuffer from) {
        long value = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            final byte next = from.get();
            value |= (long) (next & 0x7f) << shift;
            if (next >= 0) {
                return value;
            }
        }
        throw new BufferUnderflowException();
    }
}
