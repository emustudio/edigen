/* SPDX-FileCopyrightText: 2026 Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen;

import net.emustudio.edigen.nodes.Specification;
import net.emustudio.edigen.nodes.Subrule;
import net.emustudio.edigen.nodes.Variant;
import org.junit.Test;

import static net.emustudio.edigen.TestSpecs.*;
import static org.junit.Assert.*;

public class DecisionTreeTest {

    // InferPrePatterns

    @Test
    public void testOverlappingSubruleIsSplitByLeadingConstants() throws Exception {
        Specification spec = inferred("i = \"ld\": op(8) a(8) | \"jp\": 0x02 a(8);\nop = \"o1\": 0x01 | \"o3\": 0x03;\n");
        assertEquals("Rule: i\n"
                + "  Variant: return \"ld\"\n"
                + "    Subrule: op, length: 8, prePattern: 00000001, rule: op\n"
                + "    Subrule: a, length: 8, rule: a\n"
                + "  Variant: return \"ld\"\n"
                + "    Subrule: op, length: 8, prePattern: 00000011, rule: op\n"
                + "    Subrule: a, length: 8, rule: a\n"
                + "  Variant: return \"jp\"\n"
                + "    Pattern: 00000010\n"
                + "    Subrule: a, length: 8, rule: a\n", dump(rule(spec, "i")));
    }

    @Test
    public void testSplitVariantKeepsReturnedSubrule() throws Exception {
        Specification spec = inferred("i = r: op(8) r(8) | \"jp\": 0x02 r(8);\nop = \"o1\": 0x01 | \"o3\": 0x03;\n");
        for (Variant variant : rule(spec, "i").getChildren(Variant.class).subList(0, 2)) {
            assertSame(variant.getChildren(Subrule.class).get(1), variant.getReturnSubrule());
        }
    }

    @Test
    public void testSubruleWhichDoesNotOverlapIsUnchanged() throws Exception {
        String rules = "i = \"ld\": 0x01 op(8) | \"jp\": 0x02 op(8);\nop = \"o1\": 0x01 | \"o3\": 0x03;\n";
        assertEquals(dump(rule(resolve(spec(rules)), "i")), dump(rule(inferred(rules), "i")));
    }

    @Test
    public void testSubruleWithoutLeadingConstantIsUnchanged() throws Exception {
        String rules = "i = \"ld\": op(8) | \"jp\": 0x02;\nop = o: o(8);\n";
        assertEquals(dump(rule(resolve(spec(rules)), "i")), dump(rule(inferred(rules), "i")));
    }

    @Test
    public void testConstantStartingWithShorterConstantIsCovered() throws Exception {
        Specification spec = inferred("i = \"ld\": op(8) | \"jp\": 0x02;\nop = \"a\": 0x1 x(4) | \"b\": 0x12;\n");
        assertEquals("Rule: i\n"
                + "  Variant: return \"ld\"\n"
                + "    Subrule: op, length: 8, prePattern: 0001, rule: op\n"
                + "  Variant: return \"jp\"\n"
                + "    Pattern: 00000010\n", dump(rule(spec, "i")));
    }

    @Test
    public void testReferencedRuleIsSplitBeforeItsLeadingConstantsAreRead() throws Exception {
        String instruction = "i = p(8) i | \"nop\": 0x90;\n";
        String prefix = "p = s(8) | \"lock\": 0xF0;\ns = \"es\": 0x26;\n";
        String expected = "Rule: i\n"
                + "  Variant\n"
                + "    Subrule: p, length: 8, prePattern: 00100110, rule: p\n"
                + "    Subrule: i, rule: i\n"
                + "  Variant\n"
                + "    Subrule: p, length: 8, prePattern: 11110000, rule: p\n"
                + "    Subrule: i, rule: i\n"
                + "  Variant: return \"nop\"\n"
                + "    Pattern: 10010000\n";
        assertEquals(expected, dump(rule(inferred(instruction + prefix), "i")));
        assertEquals(expected, dump(rule(inferred(prefix + instruction), "i")));
    }

    // BuildDecisionTree

    @Test
    public void testConstantsAndPrePatternsAreCheckedAndSubruleStartsRecorded() throws Exception {
        Specification spec = buildTree(spec("i = \"x\": 0x1 a(4) b[0x2](4) c;\nc = \"c\": 0x3;\n"));
        assertEquals("Rule: i\n"
                + "  Mask: 111100001111, start: 0\n"
                + "    Pattern: 000100000010\n"
                + "      Variant: return \"x\"\n"
                + "        Subrule: a, start: 4, length: 4, rule: a\n"
                + "        Subrule: b, start: 8, length: 4, prePattern: 0010, rule: b\n"
                + "        Subrule: c, start: 12, rule: c\n", dump(rule(spec, "i")));
        assertEquals("Rule: a\n"
                + "  Mask: 0000, start: 0\n"
                + "    Pattern: 0000\n"
                + "      Variant: return Subrule: arg, start: 0, length: 4\n", dump(rule(spec, "a")));
    }

    @Test
    public void testVariantsAreSortedSplitIntoUnitsAndGrouped() throws Exception {
        Specification spec = buildTree(spec("i = \"long\": 0x01 0x02 0x03 0x04 0x05 | \"a\": 0x09 | \"b\": 0x0A"
                + " | \"c\": 0x01 0x02 0x03 0x04 0x06;\n"));
        assertEquals("Rule: i\n"
                + "  Mask: 11111111, start: 0\n"
                + "    Pattern: 00001001\n"
                + "      Variant: return \"a\"\n"
                + "    Pattern: 00001010\n"
                + "      Variant: return \"b\"\n"
                + "  Mask: 11111111111111111111111111111111, start: 0\n"
                + "    Pattern: 00000001000000100000001100000100\n"
                + "      Mask: 11111111, start: 32\n"
                + "        Pattern: 00000101\n"
                + "          Variant: return \"long\"\n"
                + "        Pattern: 00000110\n"
                + "          Variant: return \"c\"\n", dump(rule(spec, "i")));
    }

    @Test
    public void testRulesWithSameMasksKeepSeparateTrees() throws Exception {
        Specification spec = buildTree(spec("i = \"a\": 0x1 j(4);\nj = \"b\": 0x1 | \"c\": 0x2;\n"));
        assertEquals("Rule: j\n"
                + "  Mask: 1111, start: 0\n"
                + "    Pattern: 0001\n"
                + "      Variant: return \"b\"\n"
                + "    Pattern: 0010\n"
                + "      Variant: return \"c\"\n", dump(rule(spec, "j")));
    }

    @Test
    public void testPrePatternCannotBeLongerThanSubrule() {
        SemanticException ex = assertThrows(SemanticException.class,
                () -> buildTree(spec("i = \"x\": 0x1 b[0x1ff](4);\nb = b: b(4);\n")));
        assertEquals("Line 2: Pre-pattern length is longer than expected for subrule b", ex.getMessage());
    }

    // DetectAmbiguity

    @Test
    public void testOverlappingMasksAreAmbiguous() {
        assertAmbiguity("Line 2: Ambiguity detected in rule \"i\": Pattern: 00010010, Pattern: 00010000 (Mask: 11110000)",
                "i = \"x\": 0x1 0x2 | \"y\": 0x1 b(4);\nb = b: b(4);\n");
    }

    @Test
    public void testSamePatternIsAmbiguous() {
        assertAmbiguity("Line 2: Ambiguity detected in rule \"i\": Pattern: 0001", "i = \"x\": 0x1 | \"y\": 0x1;\n");
    }

    @Test
    public void testSamePatternBelowRuleIsAmbiguous() {
        assertAmbiguity("Line 2: Ambiguity detected in rule \"i\": Pattern: 00000101",
                "i = \"x\": 0x01 0x02 0x03 0x04 0x05 | \"y\": 0x01 0x02 0x03 0x04 0x05;\n");
    }

    // SimplifyDecisionTree

    @Test
    public void testExtraMasksAreNestedUnderDefaultPatterns() throws Exception {
        Specification spec = buildTree(spec("i = \"a\": 0x1 | \"b\": 0x2 0x3 | \"c\": 0x4 0x5 0x6;\n"));
        DecisionTree.simplify(spec);
        assertEquals("Rule: i\n"
                + "  Mask: 1111, start: 0\n"
                + "    Pattern: 0001\n"
                + "      Variant: return \"a\"\n"
                + "    Pattern: \n"
                + "      Mask: 11111111, start: 0\n"
                + "        Pattern: 00100011\n"
                + "          Variant: return \"b\"\n"
                + "        Pattern: \n"
                + "          Mask: 111111111111, start: 0\n"
                + "            Pattern: 010001010110\n"
                + "              Variant: return \"c\"\n", dump(rule(spec, "i")));
    }

    @Test
    public void testMaskWithoutCheckedBitsSkipsItsPattern() throws Exception {
        Specification spec = buildTree(spec("i = \"a\": x(8) y(8);\n"));
        DecisionTree.simplify(spec);
        assertEquals("Rule: i\n"
                + "  Mask: 0000000000000000, start: 0\n"
                + "    Variant: return \"a\"\n"
                + "      Subrule: x, start: 0, length: 8, rule: x\n"
                + "      Subrule: y, start: 8, length: 8, rule: y\n", dump(rule(spec, "i")));
    }

    /**
     * Wraps rules into a specification with the first rule as root and a format using it.
     */
    private static String spec(String rules) {
        String root = rules.substring(0, rules.indexOf(' '));
        return "root " + root + ";\n" + rules + "%%\n\"%s\" = " + root + ";\n";
    }

    private static Specification inferred(String rules) throws Exception {
        Specification specification = resolve(spec(rules));
        DecisionTree.inferPrePatterns(specification);
        return specification;
    }

    private static void assertAmbiguity(String message, String rules) {
        SemanticException ex = assertThrows(SemanticException.class,
                () -> DecisionTree.detectAmbiguity(buildTree(spec(rules))));
        assertEquals(message, ex.getMessage());
    }
}
