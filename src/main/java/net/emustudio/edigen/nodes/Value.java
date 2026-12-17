/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.nodes;

import java.util.List;

/**
 * A disassembler format value referring to a rule.
 */
public class Value extends TreeNode {
    private final String name;
    private List<String> strategies = List.of();
    private boolean optional;

    public Value(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public List<String> getStrategies() {
        return strategies;
    }

    public void setStrategies(List<String> strategies) {
        this.strategies = strategies;
    }

    public boolean isOptional() {
        return optional;
    }

    public void setOptional(boolean optional) {
        this.optional = optional;
    }

    @Override
    public String toString() {
        return "Value: " + (optional ? "[" + name + "]" : name);
    }
}
