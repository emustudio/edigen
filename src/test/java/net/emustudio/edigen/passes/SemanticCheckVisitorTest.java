/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.passes;

import net.emustudio.edigen.SemanticException;
import net.emustudio.edigen.nodes.*;
import org.junit.Before;
import org.junit.Test;

public class SemanticCheckVisitorTest {
    private Decoder decoder;
    private Variant variant;
    private Disassembler disassembler;
    private Format format;

    @Before
    public void setUp() {
        decoder = new Decoder();
        Rule rule = new Rule("rule");
        decoder.addChild(rule);
        variant = new Variant();
        rule.addChild(variant);

        disassembler = new Disassembler();
        format = new Format("");
        disassembler.addChild(format);
    }

    @Test(expected = SemanticException.class)
    public void testNotEndingSubruleMustHaveLengthSpecified() throws SemanticException {
        // rule = subrule1 subrule2 ;
        variant.addChild(new Subrule("subrule1"));
        variant.addChild(new Subrule("subrule2"));
        decoder.accept(new SemanticCheckVisitor());
    }

    @Test
    public void testEndingSubruleDoesntNeedToHaveLengthSpecified() throws SemanticException {
        // rule = subrule1 ;
        variant.addChild(new Subrule("subrule1"));
        decoder.accept(new SemanticCheckVisitor());
    }

    @Test(expected = SemanticException.class)
    public void testNonReturningValueUsedInDisassemblerThrows() throws SemanticException {
        // "" = rule
        Value value = new Value("rule");
        format.addChild(value);
        Specification specification = new Specification(decoder, disassembler);
        specification.accept(new ResolveNamesVisitor());
        specification.accept(new SemanticCheckVisitor());
    }

    @Test
    public void testReturningValueCanBeUsedInDisassembler() throws SemanticException {
        // rule = "at least something": ;
        // %%
        // "" = rule
        Value value = new Value("rule");
        format.addChild(value);
        variant.setReturnString("at least something");
        Specification specification = new Specification(decoder, disassembler);
        specification.accept(new ResolveNamesVisitor());
        specification.accept(new SemanticCheckVisitor());
    }

    @Test(expected = SemanticException.class)
    public void testTwoValuesUsedInFormatCannotBeTheSame() throws SemanticException {
        // rule = "at least something": ;
        // %%
        // "" = rule
        // "" = rule
        Value value = new Value("rule");
        format.addChild(value);

        Format format2 = new Format("");
        format2.addChild(value);
        disassembler.addChild(format2);

        variant.setReturnString("at least something");
        Specification specification = new Specification(decoder, disassembler);
        specification.accept(new ResolveNamesVisitor());
        specification.accept(new SemanticCheckVisitor());
    }

    @Test(expected = SemanticException.class)
    public void testFormatWithoutOptionalValueCannotRepeatAnotherFormat() throws SemanticException {
        // rule = "something": ;
        // other = "other": ;
        // %%
        // "" = rule
        // "" = [other] rule
        Rule other = new Rule("other");
        Variant otherVariant = new Variant();
        otherVariant.setReturnString("other");
        other.addChild(otherVariant);
        decoder.addChild(other);

        format.addChild(new Value("rule"));
        Format format2 = new Format("");
        format2.addChildren(optional(new Value("other")), new Value("rule"));
        disassembler.addChild(format2);

        variant.setReturnString("something");
        Specification specification = new Specification(decoder, disassembler);
        specification.accept(new ResolveNamesVisitor());
        specification.accept(new SemanticCheckVisitor());
    }

    @Test(expected = SemanticException.class)
    public void testFormatNeedsValueWhichIsNotOptional() throws SemanticException {
        // rule = "something": ;
        // %%
        // "" = [rule]
        format.addChild(optional(new Value("rule")));

        variant.setReturnString("something");
        Specification specification = new Specification(decoder, disassembler);
        specification.accept(new ResolveNamesVisitor());
        specification.accept(new SemanticCheckVisitor());
    }

    private static Value optional(Value value) {
        value.setOptional(true);
        return value;
    }
}
