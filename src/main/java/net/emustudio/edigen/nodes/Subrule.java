/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.nodes;

/**
 * A reference from a variant to a rule, optionally with a length and a pre-pattern.
 */
public class Subrule extends TreeNode {
    private final String name;
    private final Integer length;
    private final BitSequence prePattern;
    private Integer start;
    private Rule rule;

    /**
     * Creates a subrule.
     *
     * @param name       the referenced rule name
     * @param length     the length in bits, or null when the subrule ends the variant
     * @param prePattern the expected leading bits, or null
     */
    public Subrule(String name, Integer length, BitSequence prePattern) {
        this.name = name;
        this.length = length;
        this.prePattern = prePattern;
    }

    public String getName() {
        return name;
    }

    public Integer getLength() {
        return length;
    }

    public BitSequence getPrePattern() {
        return prePattern;
    }

    /**
     * Returns the bit offset relative to the variant start.
     *
     * @return the offset, or null before the decision tree is built
     */
    public Integer getStart() {
        return start;
    }

    public void setStart(int start) {
        this.start = start;
    }

    /**
     * Returns the referenced rule.
     *
     * @return the rule, or null for a returned value field that refers to no rule
     */
    public Rule getRule() {
        return rule;
    }

    public void setRule(Rule rule) {
        this.rule = rule;
    }

    @Override
    public String toString() {
        StringBuilder result = new StringBuilder("Subrule: ").append(name);
        if (start != null)
            result.append(", start: ").append(start);
        if (length != null)
            result.append(", length: ").append(length);
        if (prePattern != null)
            result.append(", prePattern: ").append(prePattern);
        if (rule != null)
            result.append(", rule: ").append(rule.getLabel());
        return result.toString();
    }
}
