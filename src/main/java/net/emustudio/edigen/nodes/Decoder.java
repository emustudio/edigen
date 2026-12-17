/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.nodes;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The decoder section: rules as children, plus the declared root rule names.
 */
public class Decoder extends TreeNode {
    private final List<String> rootRuleNames;
    private List<Rule> rootRules = List.of();

    public Decoder(Set<String> rootRuleNames) {
        this.rootRuleNames = new ArrayList<>(rootRuleNames);
    }

    public List<String> getRootRuleNames() {
        return rootRuleNames;
    }

    /**
     * Returns the root rules in declaration order.
     *
     * @return the root rules; empty before root rules are detected
     */
    public List<Rule> getRootRules() {
        return rootRules;
    }

    public void setRootRules(List<Rule> rootRules) {
        this.rootRules = List.copyOf(rootRules);
    }

    @Override
    public String toString() {
        return "Decoder";
    }
}
