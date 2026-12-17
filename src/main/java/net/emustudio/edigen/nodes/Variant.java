/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.nodes;

/**
 * A rule variant, which may return a string, a subrule value, or nothing.
 */
public class Variant extends TreeNode {
    private String returnString;
    private Subrule returnSubrule;

    public String getReturnString() {
        return returnString;
    }

    public void setReturnString(String returnString) {
        this.returnString = returnString;
        this.returnSubrule = null;
    }

    public Subrule getReturnSubrule() {
        return returnSubrule;
    }

    public void setReturnSubrule(Subrule returnSubrule) {
        this.returnSubrule = returnSubrule;
        this.returnString = null;
    }

    public boolean returns() {
        return returnString != null || returnSubrule != null;
    }

    @Override
    public String toString() {
        if (returnString != null) {
            return "Variant: return \"" + returnString + '"';
        }
        return returnSubrule != null ? "Variant: return " + returnSubrule : "Variant";
    }
}
