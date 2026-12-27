/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen;

import net.emustudio.edigen.nodes.*;

import java.util.*;
import java.util.function.Function;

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
        int i = 0;
        while (i < variants.size()) {
            Variant variant = variants.get(i);
            List<Variant> split = overlapsSibling(variant, variants) ? split(variant) : List.of();
            if (split.isEmpty()) {
                i++;
            } else {
                // stay at the first split variant, it may have another subrule to lift
                variants.remove(i);
                variants.addAll(i, split);
                changed = true;
            }
        }
        if (changed) {
            rule.getChildren().forEach(TreeNode::remove);
            variants.forEach(rule::addChild);
        }
    }

    private static boolean overlapsSibling(Variant variant, List<Variant> variants) {
        MaskedVariant masked = new MaskedVariant(variant);
        return variants.stream()
                .filter(sibling -> sibling != variant)
                .map(MaskedVariant::new)
                .anyMatch(masked::overlaps);
    }

    /**
     * Splits the variant by its first subrule whose rule has a leading constant in every variant. Returns no variants
     * if there is no such subrule.
     */
    private static List<Variant> split(Variant variant) {
        for (Subrule subrule : variant.getChildren(Subrule.class)) {
            if (subrule.getLength() == null || subrule.getPrePattern() != null || subrule.getRule() == null) {
                continue;
            }
            List<Variant> split = new ArrayList<>();
            for (BitSequence prePattern : leadingConstants(subrule.getRule(), subrule.getLength())) {
                split.add(copyWithPrePattern(variant, subrule, prePattern));
            }
            if (!split.isEmpty()) {
                return split;
            }
        }
        return List.of();
    }

    /**
     * Returns the shortest distinct leading constants of the rule's variants, or none if a variant has none.
     */
    private static List<BitSequence> leadingConstants(Rule rule, int maxLength) {
        List<BitSequence> constants = new ArrayList<>();
        for (Variant variant : rule.getChildren(Variant.class)) {
            BitSequence constant = leadingConstant(variant);
            if (constant.getLength() == 0) {
                return List.of();
            }
            constants.add(constant.subSequence(0, Math.min(constant.getLength(), maxLength)));
        }
        constants.sort(Comparator.comparingInt(BitSequence::getLength));
        List<BitSequence> distinct = new ArrayList<>();
        for (BitSequence constant : constants) {
            if (distinct.stream().noneMatch(constant::startsWith)) {
                distinct.add(constant);
            }
        }
        return distinct;
    }

    private static BitSequence leadingConstant(Variant variant) {
        BitSequence constant = new BitSequence();
        for (TreeNode child : variant.getChildren()) {
            if (child instanceof Subrule) {
                BitSequence prePattern = ((Subrule) child).getPrePattern();
                if (prePattern != null) {
                    constant.append(prePattern);
                }
                break;
            }
            constant.append(((Pattern) child).getBits());
        }
        return constant;
    }

    private static Variant copyWithPrePattern(Variant variant, Subrule lifted, BitSequence prePattern) {
        Variant copy = new Variant();
        copy.setLine(variant.getLine());
        copy.setReturnString(variant.getReturnString());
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
            List<MaskedVariant> variants = new ArrayList<>();
            for (Variant variant : rule.getChildren(Variant.class)) {
                locateSubrules(variant);
                variants.add(new MaskedVariant(variant));
                variant.remove();
                for (TreeNode child : variant.getChildren()) {
                    if (child instanceof Pattern || ((Subrule) child).getRule() == null) {
                        child.remove();
                    }
                }
            }
            variants.sort(Comparator.comparingInt(variant -> variant.mask.getLength()));
            variants.forEach(variant -> insert(rule, variant));
        }
    }

    private static void locateSubrules(Variant variant) throws SemanticException {
        int start = 0;
        for (TreeNode child : variant.getChildren()) {
            if (child instanceof Pattern) {
                start += ((Pattern) child).getBits().getLength();
                continue;
            }
            Subrule subrule = (Subrule) child;
            subrule.setStart(start);
            if (subrule.getLength() == null) {
                continue;
            }
            if (subrule.getPrePattern() != null && subrule.getPrePattern().getLength() > subrule.getLength()) {
                throw new SemanticException("Pre-pattern length is longer than expected for subrule "
                        + subrule.getName(), subrule);
            }
            start += subrule.getLength();
        }
    }

    private static void insert(Rule rule, MaskedVariant masked) {
        BitSequence[] masks = masked.mask.split(UNIT_SIZE_BITS);
        BitSequence[] patterns = masked.pattern.split(UNIT_SIZE_BITS);
        TreeNode node = rule;
        for (int i = 0; i < masks.length; i++) {
            node = findOrAdd(node, new Mask(masks[i], i * UNIT_SIZE_BITS), Mask.class, Mask::getBits);
            node = findOrAdd(node, new Pattern(patterns[i]), Pattern.class, Pattern::getBits);
        }
        node.addChild(masked.variant);
    }

    /**
     * Returns the parent's child with the same bits as the given one, adding the given one if there is none.
     */
    private static <T extends TreeNode> T findOrAdd(TreeNode parent, T child, Class<T> type,
                                                    Function<T, BitSequence> bits) {
        for (T existing : parent.getChildren(type)) {
            if (bits.apply(existing).equals(bits.apply(child))) {
                return existing;
            }
        }
        parent.addChild(child);
        return child;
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
                if (equalUnderMask(common, first.getBits(), second.getBits())) {
                    throw new SemanticException(String.format(AMBIGUITY, rule.getLabel())
                            + first + ", " + second + " (Mask: " + common + ")", rule);
                }
            }
        }
    }

    private static boolean equalUnderMask(BitSequence mask, BitSequence first, BitSequence second) {
        return first.and(mask).equals(second.and(mask));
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

    /**
     * A variant with its checked bits (mask) and their expected values (pattern). Constants and pre-patterns are
     * checked, other bits of subrules are not.
     */
    private static final class MaskedVariant {
        private final Variant variant;
        private final BitSequence mask = new BitSequence();
        private final BitSequence pattern = new BitSequence();

        private MaskedVariant(Variant variant) {
            this.variant = variant;
            for (TreeNode child : variant.getChildren()) {
                if (child instanceof Pattern) {
                    append(((Pattern) child).getBits(), 0);
                } else if (((Subrule) child).getLength() != null) {
                    append((Subrule) child);
                }
            }
        }

        private void append(Subrule subrule) {
            int length = subrule.getLength();
            BitSequence prePattern = subrule.getPrePattern();
            int checked = prePattern == null ? 0 : Math.min(prePattern.getLength(), length);
            append(checked == 0 ? new BitSequence() : prePattern.subSequence(0, checked), length - checked);
        }

        private void append(BitSequence checked, int uncheckedLength) {
            mask.append(new BitSequence(checked.getLength(), true));
            mask.append(new BitSequence(uncheckedLength));
            pattern.append(checked);
            pattern.append(new BitSequence(uncheckedLength));
        }

        private boolean overlaps(MaskedVariant other) {
            return equalUnderMask(mask.and(other.mask), pattern, other.pattern);
        }
    }
}
