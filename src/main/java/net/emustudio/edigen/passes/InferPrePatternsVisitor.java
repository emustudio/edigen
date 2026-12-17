/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.passes;

import net.emustudio.edigen.SemanticException;
import net.emustudio.edigen.Visitor;
import net.emustudio.edigen.misc.BitSequence;
import net.emustudio.edigen.nodes.Pattern;
import net.emustudio.edigen.nodes.Rule;
import net.emustudio.edigen.nodes.Subrule;
import net.emustudio.edigen.nodes.TreeNode;
import net.emustudio.edigen.nodes.Variant;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * A visitor which lifts the leading constant bits of a referenced rule into the variant referencing it.
 * <p>
 * A subrule with a length and no pre-pattern leaves its bits unchecked in the parent variant, so a variant like
 * {@code prefix(8) instruction} overlaps every sibling variant. When such a variant overlaps a sibling and every
 * variant of the referenced rule starts with constant bits, the variant is split into one variant per leading
 * constant, written as a pre-pattern:
 * <pre>
 *   instruction = prefix(8) instruction | "nop": 0x90;
 *   prefix = "lock %s": 0xF0 | "rep %s": 0xF3;
 * </pre>
 * becomes
 * <pre>
 *   instruction = prefix[0xF0](8) instruction | prefix[0xF3](8) instruction | "nop": 0x90;
 * </pre>
 * The split variants decode exactly the inputs of the original one. Variants which do not overlap any sibling are
 * left unchanged, so the generated decoder does not grow without need.
 * <p>
 * Expectation of the tree at input: variants contain the original subrules and constant patterns, before
 * {@link MergePatternsVisitor}.
 */
public class InferPrePatternsVisitor extends Visitor {

    /**
     * Constructs a new infer-pre-patterns visitor.
     */
    public InferPrePatternsVisitor() {
    }

    /**
     * Splits the variants of the rule which overlap a sibling variant.
     *
     * @param rule the rule node
     * @throws SemanticException never
     */
    @Override
    public void visit(Rule rule) throws SemanticException {
        List<Variant> variants = new ArrayList<>();
        for (TreeNode child : rule.getChildren()) {
            variants.add((Variant) child);
        }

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
            for (TreeNode child : rule.getChildren()) {
                child.remove();
            }
            for (Variant variant : variants) {
                rule.addChild(variant);
            }
        }
    }

    private static boolean overlapsSibling(Variant variant, List<Variant> variants) {
        BitSequence[] own = maskAndPattern(variant);
        for (Variant sibling : variants) {
            if (sibling != variant && overlaps(own, maskAndPattern(sibling))) {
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

    // Mirrors MergePatternsVisitor: constants and pre-patterns are checked, other subrule bits are not.
    private static BitSequence[] maskAndPattern(Variant variant) {
        BitSequence mask = new BitSequence();
        BitSequence pattern = new BitSequence();
        for (TreeNode child : variant.getChildren()) {
            if (child instanceof Pattern) {
                BitSequence bits = ((Pattern) child).getBits();
                mask.append(new BitSequence(bits.getLength(), true));
                pattern.append(bits);
            } else if (child instanceof Subrule && ((Subrule) child).getLength() != null) {
                Subrule subrule = (Subrule) child;
                int length = subrule.getLength();
                int checked = 0;
                if (subrule.getPrePattern() != null) {
                    BitSequence bits = subrule.getPrePattern().getBits();
                    checked = Math.min(bits.getLength(), length);
                    mask.append(new BitSequence(checked, true));
                    pattern.append(bits.subSequence(0, checked));
                }
                mask.append(new BitSequence(length - checked, false));
                pattern.append(new BitSequence(length - checked, false));
            }
        }
        return new BitSequence[]{mask, pattern};
    }

    private static List<Variant> split(Variant variant) {
        for (TreeNode child : variant.getChildren()) {
            if (!(child instanceof Subrule)) {
                continue;
            }
            Subrule subrule = (Subrule) child;
            if (subrule.getLength() == null || subrule.getPrePattern() != null || subrule.getRule() == null
                    || subrule == variant.getReturnSubrule()) {
                continue;
            }
            List<BitSequence> prePatterns = leadingConstants(subrule.getRule(), subrule.getLength());
            if (prePatterns == null) {
                continue;
            }
            List<Variant> split = new ArrayList<>();
            for (BitSequence prePattern : prePatterns) {
                split.add(copyWithPrePattern(variant, subrule, prePattern));
            }
            return split;
        }
        return null;
    }

    /**
     * Returns the distinct leading constants of the rule variants, or null if a variant has none.
     * A constant which starts with a shorter one is covered by it and omitted.
     */
    private static List<BitSequence> leadingConstants(Rule rule, int length) {
        List<BitSequence> constants = new ArrayList<>();
        for (TreeNode child : rule.getChildren()) {
            BitSequence constant = leadingConstant((Variant) child, length);
            if (constant.getLength() == 0) {
                return null;
            }
            constants.add(constant);
        }
        constants.sort(Comparator.comparingInt(BitSequence::getLength));

        List<BitSequence> distinct = new ArrayList<>();
        for (BitSequence constant : constants) {
            boolean covered = false;
            for (BitSequence shorter : distinct) {
                if (constant.subSequence(0, shorter.getLength()).equals(shorter)) {
                    covered = true;
                    break;
                }
            }
            if (!covered) {
                distinct.add(constant);
            }
        }
        return distinct;
    }

    private static BitSequence leadingConstant(Variant variant, int length) {
        BitSequence constant = new BitSequence();
        for (TreeNode child : variant.getChildren()) {
            if (child instanceof Pattern) {
                constant.append(((Pattern) child).getBits());
            } else {
                if (child instanceof Subrule && ((Subrule) child).getPrePattern() != null) {
                    constant.append(((Subrule) child).getPrePattern().getBits());
                }
                break;
            }
        }
        return constant.subSequence(0, Math.min(constant.getLength(), length));
    }

    private static Variant copyWithPrePattern(Variant variant, Subrule lifted, BitSequence prePattern) {
        Variant copy = (Variant) variant.shallowCopy();
        copy.setLine(variant.getLine());
        for (TreeNode child : variant.getChildren()) {
            TreeNode childCopy;
            if (child == lifted) {
                Subrule subrule = new Subrule(lifted.getName(), lifted.getLength(), new Pattern(prePattern));
                subrule.setRule(lifted.getRule());
                childCopy = subrule;
            } else {
                childCopy = child.copy();
            }
            childCopy.setLine(child.getLine());
            copy.addChild(childCopy);
            if (child == variant.getReturnSubrule()) {
                copy.setReturnSubrule((Subrule) childCopy);
            }
        }
        return copy;
    }
}
