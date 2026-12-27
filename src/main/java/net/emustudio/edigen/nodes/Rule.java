/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.nodes;

import java.util.List;
import java.util.Locale;

/**
 * A decoder rule with one or more names.
 */
public class Rule extends TreeNode {
    private final List<String> names;
    private String rootRuleName;

    public Rule(List<String> names) {
        this.names = List.copyOf(names);
    }

    /**
     * Returns the name of the constant generated for a rule name.
     *
     * @param ruleName the rule name
     * @return the constant name
     */
    public static String fieldName(String ruleName) {
        return ruleName.toUpperCase(Locale.ROOT);
    }

    public List<String> getNames() {
        return names;
    }

    public String getLabel() {
        return String.join(", ", names);
    }

    /**
     * Checks whether any variant of this rule returns a value.
     *
     * @return true if the rule can return a value
     */
    public boolean returns() {
        return getDescendants(Variant.class).stream().anyMatch(Variant::returns);
    }

    public boolean isRoot() {
        return rootRuleName != null;
    }

    /**
     * Returns the name under which this rule was declared as root.
     *
     * @return the root name, or null if the rule is not a root rule
     */
    public String getRootRuleName() {
        return rootRuleName;
    }

    public void setRootRuleName(String rootRuleName) {
        this.rootRuleName = rootRuleName;
    }

    @Override
    public String toString() {
        return "Rule: " + getLabel();
    }
}
