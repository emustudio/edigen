/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.nodes;

/**
 * A disassembler format string with its values as children.
 */
public class Format extends TreeNode {
    private final String formatString;

    public Format(String formatString) {
        this.formatString = formatString;
    }

    public String getFormatString() {
        return formatString;
    }

    @Override
    public String toString() {
        return "Format: \"" + formatString + '"';
    }
}
