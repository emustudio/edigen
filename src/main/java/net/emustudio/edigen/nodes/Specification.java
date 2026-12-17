/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.nodes;

/**
 * The root of a parsed specification.
 */
public class Specification extends TreeNode {
    private final Decoder decoder;
    private final Disassembler disassembler;

    public Specification(Decoder decoder, Disassembler disassembler) {
        this.decoder = decoder;
        this.disassembler = disassembler;
        addChild(decoder);
        addChild(disassembler);
    }

    public Decoder getDecoder() {
        return decoder;
    }

    public Disassembler getDisassembler() {
        return disassembler;
    }

    @Override
    public String toString() {
        return "Specification";
    }
}
