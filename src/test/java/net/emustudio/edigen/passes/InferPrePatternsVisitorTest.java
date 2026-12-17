/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.passes;

import net.emustudio.edigen.SemanticException;
import net.emustudio.edigen.nodes.Decoder;
import net.emustudio.edigen.nodes.Rule;
import net.emustudio.edigen.nodes.Subrule;
import net.emustudio.edigen.nodes.TreeNode;
import net.emustudio.edigen.nodes.Variant;
import org.junit.Before;
import org.junit.Test;

import static net.emustudio.edigen.passes.PassUtils.*;
import static org.junit.Assert.assertSame;

public class InferPrePatternsVisitorTest {
    private Decoder decoder;

    @Before
    public void setUp() {
        decoder = new Decoder();
    }

    @Test
    public void testOverlappingSubruleIsSplitByLeadingConstants() throws SemanticException {
        // instruction = prefix(8) instruction | "nop": 0x90;
        // prefix = "es": 0x26 | "lock": 0xF0;
        Rule instruction = rule("instruction",
                mkVariant().addChildren(mkSubrule("prefix", 8, null), mkSubrule("instruction")),
                nest(mkVariant("nop"), mkPattern("10010000")));
        Rule prefix = rule("prefix",
                nest(mkVariant("es"), mkPattern("00100110")),
                nest(mkVariant("lock"), mkPattern("11110000")));

        transform(instruction, prefix);

        assertTreesAreEqual(instruction, rule("instruction",
                mkVariant().addChildren(
                        resolved(mkSubrule("prefix", 8, mkPattern("00100110")), prefix),
                        resolved(mkSubrule("instruction"), instruction)),
                mkVariant().addChildren(
                        resolved(mkSubrule("prefix", 8, mkPattern("11110000")), prefix),
                        resolved(mkSubrule("instruction"), instruction)),
                nest(mkVariant("nop"), mkPattern("10010000"))));
    }

    @Test
    public void testSplitVariantKeepsReturnedSubrule() throws SemanticException {
        // instruction = arg: prefix(8) arg(8) | "nop": 0x90;
        // prefix = "es": 0x26 | "lock": 0xF0;
        Subrule arg = mkSubrule("arg", 8, null);
        Rule instruction = rule("instruction",
                mkVariant(arg).addChildren(mkSubrule("prefix", 8, null), arg),
                nest(mkVariant("nop"), mkPattern("10010000")));
        Rule prefix = rule("prefix",
                nest(mkVariant("es"), mkPattern("00100110")),
                nest(mkVariant("lock"), mkPattern("11110000")));

        transform(instruction, prefix);

        for (int i = 0; i < 2; i++) {
            Variant variant = (Variant) instruction.getChild(i);
            assertSame(variant.getChild(1), variant.getReturnSubrule());
        }
    }

    @Test
    public void testSubruleWhichDoesNotOverlapIsUnchanged() throws SemanticException {
        // instruction = "add": 0x80 reg(8) | "sub": 0x81 reg(8);
        // reg = "a": 0x00 | "b": 0x01;
        Rule instruction = rule("instruction",
                mkVariant("add").addChildren(mkPattern("10000000"), mkSubrule("reg", 8, null)),
                mkVariant("sub").addChildren(mkPattern("10000001"), mkSubrule("reg", 8, null)));
        Rule reg = rule("reg",
                nest(mkVariant("a"), mkPattern("00000000")),
                nest(mkVariant("b"), mkPattern("00000001")));

        transform(instruction, reg);

        assertTreesAreEqual(instruction, rule("instruction",
                mkVariant("add").addChildren(mkPattern("10000000"), resolved(mkSubrule("reg", 8, null), reg)),
                mkVariant("sub").addChildren(mkPattern("10000001"), resolved(mkSubrule("reg", 8, null), reg))));
    }

    @Test
    public void testSubruleWithoutLeadingConstantIsUnchanged() throws SemanticException {
        // instruction = prefix(8) instruction | "nop": 0x90;
        // prefix = "es": 0x26 | any: any(8);
        Subrule any = mkSubrule("any", 8, null);
        Rule instruction = rule("instruction",
                mkVariant().addChildren(mkSubrule("prefix", 8, null), mkSubrule("instruction")),
                nest(mkVariant("nop"), mkPattern("10010000")));
        Rule prefix = rule("prefix",
                nest(mkVariant("es"), mkPattern("00100110")),
                nest(mkVariant(any), any));

        transform(instruction, prefix);

        assertTreesAreEqual(instruction, rule("instruction",
                mkVariant().addChildren(
                        resolved(mkSubrule("prefix", 8, null), prefix),
                        resolved(mkSubrule("instruction"), instruction)),
                nest(mkVariant("nop"), mkPattern("10010000"))));
    }

    @Test
    public void testConstantStartingWithShorterConstantIsCovered() throws SemanticException {
        // instruction = prefix(8) instruction | "nop": 0x90;
        // prefix = "seg": 0010 seg(4) | "es": 0x26;
        Rule instruction = rule("instruction",
                mkVariant().addChildren(mkSubrule("prefix", 8, null), mkSubrule("instruction")),
                nest(mkVariant("nop"), mkPattern("10010000")));
        Rule prefix = rule("prefix",
                mkVariant("seg").addChildren(mkPattern("0010"), mkSubrule("seg", 4, null)),
                nest(mkVariant("es"), mkPattern("00100110")));

        transform(instruction, prefix);

        assertTreesAreEqual(instruction, rule("instruction",
                mkVariant().addChildren(
                        resolved(mkSubrule("prefix", 8, mkPattern("0010")), prefix),
                        resolved(mkSubrule("instruction"), instruction)),
                nest(mkVariant("nop"), mkPattern("10010000"))));
    }

    private void transform(Rule... rules) throws SemanticException {
        decoder.addChildren(rules);
        decoder.accept(new ResolveNamesVisitor());
        decoder.accept(new InferPrePatternsVisitor());
    }

    private static Rule rule(String name, TreeNode... variants) {
        Rule rule = mkRule(name);
        rule.addChildren(variants);
        return rule;
    }

    private static Subrule resolved(Subrule subrule, Rule rule) {
        return subrule.setRule(rule);
    }
}
