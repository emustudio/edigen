/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.nodes;

/**
 * Constant bits; in the decision tree, the masked bits a branch matches.
 */
public class Pattern extends TreeNode {
    private final BitSequence bits;

    public Pattern(BitSequence bits) {
        this.bits = bits;
    }

    public BitSequence getBits() {
        return bits;
    }

    @Override
    public String toString() {
        return "Pattern: " + bits;
    }
}
