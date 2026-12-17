/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen;

import net.emustudio.edigen.nodes.*;

import java.util.*;

/**
 * Turns each rule's variants into a decision tree of masks and patterns, one 32-bit unit per level:
 * <pre>
 * Rule
 *   Mask (start 0)
 *     Pattern
 *       Mask (start 32)
 *         Pattern
 *           Variant (with its subrules)
 * </pre>
 * Variants sharing leading units share tree nodes; variants with shorter masks come first.
 */
final class DecisionTree {
    static final int UNIT_SIZE_BITS = 32;
    private static final String AMBIGUITY = "Ambiguity detected in rule \"%s\": ";

    private DecisionTree() {
    }

    /**
     * Splits a variant whose fixed-length subrule leaves it overlapping a sibling into one variant per leading
     * constant of the referenced rule, so the parent mask can tell them apart. Referenced rules are split first,
     * so their inferred pre-patterns count as leading constants regardless of declaration order.
     */
    static void inferPrePatterns(Specification specification) {
        Set<Rule> visited = new HashSet<>();
        for (Rule rule : specification.getDecoder().getChildren(Rule.class)) {
            inferPrePatterns(rule, visited);
        }
    }

    private static void inferPrePatterns(Rule rule, Set<Rule> visited) {
        if (!visited.add(rule)) {
            return;
        }
        for (Subrule subrule : rule.getDescendants(Subrule.class)) {
            if (subrule.getRule() != null) {
                inferPrePatterns(subrule.getRule(), visited);
            }
        }
        List<Variant> variants = rule.getChildren(Variant.class);
        boolean changed = false;
        for (int i = 0; i < variants.size(); i++) {
            Variant variant = variants.get(i);
            if (!overlapsSibling(variant, variants)) {
                continue;
            }
            List<Variant> split = split(variant);
            if (split != null) {
                variants.remove(i);
                variants.addAll(i, split);
                changed = true;
                i--; // a split variant may have another subrule to lift
            }
        }
        if (changed) {
            rule.getChildren().forEach(TreeNode::remove);
            variants.forEach(rule::addChild);
        }
    }

    private static boolean overlapsSibling(Variant variant, List<Variant> variants) {
        BitSequence[] own = maskAndPattern(variant, true);
        for (Variant sibling : variants) {
            if (sibling != variant && overlaps(own, maskAndPattern(sibling, true))) {
                return true;
            }
        }
        return false;
    }

    private static boolean overlaps(BitSequence[] first, BitSequence[] second) {
        int length = Math.min(first[0].getLength(), second[0].getLength());
        for (int i = 0; i < length; i++) {
            if (first[0].get(i) && second[0].get(i) && first[1].get(i) != second[1].get(i)) {
                return false;
            }
        }
        return true;
    }

    private static List<Variant> split(Variant variant) {
        for (Subrule subrule : variant.getChildren(Subrule.class)) {
            if (subrule.getLength() == null || subrule.getPrePattern() != null || subrule.getRule() == null
                    || subrule == variant.getReturnSubrule()) {
                continue;
            }
            List<BitSequence> prePatterns = leadingConstants(subrule.getRule(), subrule.getLength());
            if (prePatterns != null) {
                List<Variant> split = new ArrayList<>();
                for (BitSequence prePattern : prePatterns) {
                    split.add(copyWithPrePattern(variant, subrule, prePattern));
                }
                return split;
            }
        }
        return null;
    }

    /**
     * Returns the shortest distinct leading constants of the rule's variants, or null if a variant has none.
     */
    private static List<BitSequence> leadingConstants(Rule rule, int length) {
        List<BitSequence> constants = new ArrayList<>();
        for (Variant variant : rule.getChildren(Variant.class)) {
            BitSequence constant = new BitSequence();
            for (TreeNode child : variant.getChildren()) {
                if (child instanceof Pattern) {
                    constant.append(((Pattern) child).getBits());
                    continue;
                }
                if (child instanceof Subrule && ((Subrule) child).getPrePattern() != null) {
                    constant.append(((Subrule) child).getPrePattern());
                }
                break;
            }
            if (constant.getLength() == 0) {
                return null;
            }
            constants.add(constant.subSequence(0, Math.min(constant.getLength(), length)));
        }
        constants.sort(Comparator.comparingInt(BitSequence::getLength));
        List<BitSequence> distinct = new ArrayList<>();
        for (BitSequence constant : constants) {
            if (distinct.stream().noneMatch(shorter ->
                    constant.subSequence(0, shorter.getLength()).equals(shorter))) {
                distinct.add(constant);
            }
        }
        return distinct;
    }

    private static Variant copyWithPrePattern(Variant variant, Subrule lifted, BitSequence prePattern) {
        Variant copy = new Variant();
        copy.setLine(variant.getLine());
        if (variant.getReturnString() != null) {
            copy.setReturnString(variant.getReturnString());
        }
        for (TreeNode child : variant.getChildren()) {
            TreeNode childCopy;
            if (child instanceof Pattern) {
                childCopy = new Pattern(((Pattern) child).getBits());
            } else {
                Subrule subrule = (Subrule) child;
                Subrule subruleCopy = new Subrule(subrule.getName(), subrule.getLength(),
                        subrule == lifted ? prePattern : subrule.getPrePattern());
                subruleCopy.setRule(subrule.getRule());
                if (subrule == variant.getReturnSubrule()) {
                    copy.setReturnSubrule(subruleCopy);
                }
                childCopy = subruleCopy;
            }
            childCopy.setLine(child.getLine());
            copy.addChild(childCopy);
        }
        return copy;
    }

    /**
     * Replaces each rule's variants with the decision tree. Constants and pre-patterns become checked mask bits,
     * subrule bits are skipped; subrules that refer to no rule are dropped after their start is recorded.
     */
    static void build(Specification specification) throws SemanticException {
        for (Rule rule : specification.getDecoder().getChildren(Rule.class)) {
            List<Variant> variants = rule.getChildren(Variant.class);
            List<BitSequence[]> bits = new ArrayList<>();
            for (Variant variant : variants) {
                for (Subrule subrule : variant.getChildren(Subrule.class)) {
                    checkPrePattern(subrule);
                }
                bits.add(maskAndPattern(variant, false));
                for (TreeNode child : variant.getChildren()) {
                    if (child instanceof Pattern || ((Subrule) child).getRule() == null) {
                        child.remove();
                    }
                }
                variant.remove();
            }

            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < variants.size(); i++) {
                order.add(i);
            }
            order.sort(Comparator.comparingInt(i -> bits.get(i)[0].getLength()));
            for (int i : order) {
                insert(rule, variants.get(i), bits.get(i)[0], bits.get(i)[1]);
            }
        }
    }

    private static void checkPrePattern(Subrule subrule) throws SemanticException {
        if (subrule.getLength() != null && subrule.getPrePattern() != null
                && subrule.getPrePattern().getLength() > subrule.getLength()) {
            throw new SemanticException("Pre-pattern length is longer than expected for subrule "
                    + subrule.getName(), subrule);
        }
    }

    /**
     * Returns the variant's mask (checked bits) and pattern (their values). When not just measuring, records
     * each subrule's start offset.
     */
    private static BitSequence[] maskAndPattern(Variant variant, boolean measureOnly) {
        BitSequence mask = new BitSequence();
        BitSequence pattern = new BitSequence();
        for (TreeNode child : variant.getChildren()) {
            if (child instanceof Pattern) {
                BitSequence constant = ((Pattern) child).getBits();
                mask.append(new BitSequence(constant.getLength(), true));
                pattern.append(constant);
                continue;
            }
            Subrule subrule = (Subrule) child;
            if (!measureOnly) {
                subrule.setStart(mask.getLength());
            }
            if (subrule.getLength() != null) {
                int length = subrule.getLength();
                int checked = 0;
                if (subrule.getPrePattern() != null) {
                    checked = Math.min(subrule.getPrePattern().getLength(), length);
                    mask.append(new BitSequence(checked, true));
                    pattern.append(subrule.getPrePattern().subSequence(0, checked));
                }
                mask.append(new BitSequence(length - checked, false));
                pattern.append(new BitSequence(length - checked, false));
            }
        }
        return new BitSequence[]{mask, pattern};
    }

    private static void insert(Rule rule, Variant variant, BitSequence mask, BitSequence pattern) {
        BitSequence[] masks = mask.split(UNIT_SIZE_BITS);
        BitSequence[] patterns = pattern.split(UNIT_SIZE_BITS);
        TreeNode node = rule;
        for (int i = 0; i < masks.length; i++) {
            Mask unitMask = findByBits(node.getChildren(Mask.class), masks[i]);
            if (unitMask == null) {
                unitMask = new Mask(masks[i], i * UNIT_SIZE_BITS);
                node.addChild(unitMask);
            }
            Pattern unitPattern = findByBits(unitMask.getChildren(Pattern.class), patterns[i]);
            if (unitPattern == null) {
                unitPattern = new Pattern(patterns[i]);
                unitMask.addChild(unitPattern);
            }
            node = unitPattern;
        }
        node.addChild(variant);
    }

    private static <T extends TreeNode> T findByBits(List<T> nodes, BitSequence bits) {
        for (T node : nodes) {
            BitSequence nodeBits = node instanceof Mask ? ((Mask) node).getBits() : ((Pattern) node).getBits();
            if (nodeBits.equals(bits)) {
                return node;
            }
        }
        return null;
    }

    /**
     * Fails if two top-level mask/pattern pairs can match the same input, or if one pattern leads to more than
     * one variant or mask.
     */
    static void detectAmbiguity(Specification specification) throws SemanticException {
        for (Rule rule : specification.getDecoder().getChildren(Rule.class)) {
            List<Mask> masks = rule.getChildren(Mask.class);
            for (int i = 0; i < masks.size(); i++) {
                for (int j = i + 1; j < masks.size(); j++) {
                    detectOverlappingMasks(rule, masks.get(i), masks.get(j));
                }
            }
            for (Mask mask : masks) {
                detectAmbiguousPatterns(rule, mask);
            }
        }
    }

    private static void detectOverlappingMasks(Rule rule, Mask firstMask, Mask secondMask) throws SemanticException {
        BitSequence common = firstMask.getBits().and(secondMask.getBits());
        for (Pattern first : firstMask.getChildren(Pattern.class)) {
            for (Pattern second : secondMask.getChildren(Pattern.class)) {
                if (first.getBits().and(common).equals(second.getBits().and(common))) {
                    throw new SemanticException(String.format(AMBIGUITY, rule.getLabel())
                            + first + ", " + second + " (Mask: " + common + ")", rule);
                }
            }
        }
    }

    private static void detectAmbiguousPatterns(Rule rule, Mask mask) throws SemanticException {
        for (Pattern pattern : mask.getChildren(Pattern.class)) {
            if (pattern.childCount() > 1) {
                throw new SemanticException(String.format(AMBIGUITY, rule.getLabel()) + pattern, rule);
            }
            for (Mask child : pattern.getChildren(Mask.class)) {
                detectAmbiguousPatterns(rule, child);
            }
        }
    }

    /**
     * Gives every node at most one mask child, nesting extra masks under a default (empty) pattern of the
     * first one, then removes the switch level of masks with no checked bits.
     */
    static void simplify(Specification specification) {
        for (Rule rule : specification.getDecoder().getChildren(Rule.class)) {
            narrowMasks(rule);
            pruneZeroMasks(rule);
        }
    }

    private static void narrowMasks(TreeNode node) {
        List<Mask> masks = node.getChildren(Mask.class);
        if (masks.size() > 1) {
            Pattern defaultPattern = new Pattern(new BitSequence());
            masks.subList(1, masks.size()).forEach(defaultPattern::addChild);
            masks.get(0).addChild(defaultPattern);
        }
        for (Mask mask : node.getChildren(Mask.class)) {
            mask.getChildren(Pattern.class).forEach(DecisionTree::narrowMasks);
        }
    }

    private static void pruneZeroMasks(TreeNode node) {
        for (TreeNode child : node.getChildren()) {
            if (child instanceof Mask && ((Mask) child).getBits().containsOnly(false)) {
                TreeNode pattern = child.getChild(0);
                TreeNode next = pattern.getChild(0);
                pattern.remove();
                child.addChild(next);
            }
            pruneZeroMasks(child);
        }
    }
}
