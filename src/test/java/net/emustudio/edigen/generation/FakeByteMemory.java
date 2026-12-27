/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.generation;

import net.emustudio.emulib.plugin.memory.MemoryContext;
import net.emustudio.emulib.plugin.memory.MemoryListener;

import java.util.HashMap;
import java.util.Map;

/**
 * A trivial in-memory {@code MemoryContext<Byte>} used by the cache
 * tests.  Each address defaults to {@code 0x00}; callers may
 * {@link #writeBytes(int, byte[])} to set arbitrary content.
 * <p>
 * A {@link #peekCount} counter is exposed so tests can verify that
 * the generated decoder peeks memory on every {@code decode()} call.
 * Reading fails, because decoding must not have side effects.
 */
class FakeByteMemory implements MemoryContext<Byte> {

    private final Map<Integer, Byte> data = new HashMap<>();

    /** Number of times {@link #peek(int)} was called. */
    int peekCount = 0;

    // ---- convenience helpers for tests ----

    /**
     * Writes a raw byte array starting at {@code position}.
     */
    void writeBytes(int position, byte[] bytes) {
        for (int i = 0; i < bytes.length; i++) {
            data.put(position + i, bytes[i]);
        }
    }

    // ---- MemoryContext implementation ----

    @Override
    public Byte read(int position) {
        throw new AssertionError("The decoder must peek memory");
    }

    @Override
    public Byte[] read(int position, int count) {
        throw new AssertionError("The decoder must peek memory");
    }

    @Override
    public void write(int position, Byte value) {
        data.put(position, value);
    }

    @Override
    public void write(int position, Byte[] values) {
        for (int i = 0; i < values.length; i++) {
            data.put(position + i, values[i]);
        }
    }

    @Override
    public Byte peek(int position) {
        peekCount++;
        return data.getOrDefault(position, (byte) 0);
    }

    @Override
    public Class<Byte> getCellType() {
        return Byte.class;
    }

    @Override
    public void addMemoryListener(MemoryListener listener) {
    }

    @Override
    public void removeMemoryListener(MemoryListener listener) {
    }
}
