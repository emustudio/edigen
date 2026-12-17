/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.nodes;

/**
 * A decision-tree node selecting the instruction bits compared by its child patterns.
 */
public class Mask extends TreeNode {
    private final BitSequence bits;
    private final int start;

    /**
     * Creates a mask.
     *
     * @param bits  the mask bits
     * @param start the offset of the first bit, relative to the rule start
     */
    public Mask(BitSequence bits, int start) {
        this.bits = bits;
        this.start = start;
    }

    public BitSequence getBits() {
        return bits;
    }

    public int getStart() {
        return start;
    }

    @Override
    public String toString() {
        return "Mask: " + bits + ", start: " + start;
    }
}
