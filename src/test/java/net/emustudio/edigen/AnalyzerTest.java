/* SPDX-FileCopyrightText: 2026 Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen;

import net.emustudio.edigen.nodes.*;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static net.emustudio.edigen.TestSpecs.*;
import static org.junit.Assert.*;

public class AnalyzerTest {

    // ResolveNames

    @Test
    public void testSubrulesAndReturnedSubruleAreLinked() throws Exception {
        Specification spec = resolve("root a;\na = r: 0x1 b(4) r(4);\nb = \"b\": 0x2;\n%%\n\"%s\" = a;\n");
        Variant variant = rule(spec, "a").getChildren(Variant.class).get(0);
        List<Subrule> subrules = variant.getChildren(Subrule.class);
        assertSame(rule(spec, "b"), subrules.get(0).getRule());
        assertNull(subrules.get(1).getRule());
        assertSame(subrules.get(1), variant.getReturnSubrule());
    }

    @Test
    public void testUnknownSubruleWithLengthBecomesImplicitRule() throws Exception {
        Specification spec = resolve("root a;\na = \"x\": 0x1 imm(8) | \"y\": 0x2 imm(8);\n%%\n\"%s %x\" = a imm;\n");
        Rule imm = rule(spec, "imm");
        assertEquals("Rule: imm\n  Variant: return Subrule: arg, length: 8\n    Subrule: arg, length: 8\n", dump(imm));
        assertSame(imm, spec.getDecoder().getChildren(Rule.class).get(1));
        for (Variant variant : rule(spec, "a").getChildren(Variant.class)) {
            assertSame(imm, variant.getChildren(Subrule.class).get(0).getRule());
        }
    }

    @Test
    public void testResolveNamesErrors() {
        assertError("Line 3: Rule \"a\" is defined multiple times",
                "root a;\na = \"x\": 0x1;\na = \"y\": 0x2;\n%%\n\"%s\" = a;\n");
        assertError("Line 2: Rule \"b\" is defined multiple times",
                "root a;\na, b, b = \"x\": 0x1;\n%%\n\"%s\" = a;\n");
        assertError("Line 3: Rule field \"A\" is generated multiple times",
                "root a;\na = \"x\": 0x1;\nA = \"y\": 0x2;\n%%\n\"%s\" = a;\n");
        assertError("Line 2: Subrule \"b\" is present multiple times in a variant which returns it",
                "root a;\na = b: b(8) b(8);\n%%\n\"%s\" = a;\n");
        assertError("Line 2: Subrule \"b\" refers to a nonexistent rule",
                "root a;\na = \"x\": 0x1 b;\n%%\n\"%s\" = a;\n");
        assertError("Line 2: Variant returns nonexistent subrule \"b\"",
                "root a;\na = b: 0x1;\n%%\n\"%s\" = a;\n");
        assertError("Line 2: Implicit subrule \"b\" is used with lengths 8 and 4",
                "root a;\na = \"x\": 0x1 b(8) | \"y\": 0x2 b(4);\n%%\n\"%s\" = a;\n");
        assertError("Line 4: Disassembler value \"zz\" refers to a nonexistent rule",
                "root a;\na = \"x\": 0x1;\n%%\n\"%s\" = zz;\n");
    }

    // DetectRootRules

    @Test
    public void testRootRulesAreDetectedInDeclarationOrder() throws Exception {
        Specification spec = resolve("root data, instr;\ninstr = \"a\": 0x1;\nd, data = d: d(8);\n%%\n\"%s\" = instr;\n");
        Decoder decoder = spec.getDecoder();
        assertEquals(List.of(rule(spec, "data"), rule(spec, "instr")), decoder.getRootRules());
        assertEquals("data", rule(spec, "data").getRootRuleName());
        assertTrue(rule(spec, "instr").isRoot());
    }

    @Test
    public void testRootNameMayPrecedeOtherNamesOfItsRule() throws Exception {
        Specification spec = resolve("root a;\na, b = \"x\": 0x1;\n%%\n\"%s\" = a;\n");
        assertEquals("a", rule(spec, "a").getRootRuleName());
    }

    @Test
    public void testDetectRootRulesErrors() {
        assertError("Root rules were not defined: [q, r]", "root a, q, r;\na = \"x\": 0x1;\n%%\n\"%s\" = a;\n");
        assertError("Line 2: The rule was declared as root more than once (with another name)",
                "root a, b;\na, b = \"x\": 0x1;\n%%\n\"%s\" = a;\n");
    }

    // DetectUnusedRules

    @Test
    public void testUnusedRuleIsDetected() throws Exception {
        Specification spec = resolve("root a;\na = \"x\": 0x1;\nb = \"y\": 0x2;\n%%\n\"%s\" = a;\n");
        SemanticException ex = assertThrows(SemanticException.class, () -> Analyzer.detectUnusedRules(spec));
        assertEquals("Line 3: Unused rule detected: \"b\"", ex.getMessage());
    }

    @Test
    public void testRulesReachableFromAnyRootRuleAreNotUnused() throws Exception {
        Analyzer.detectUnusedRules(resolve("root a, d;\na = \"x\": 0x1 b(8);\nb = \"y\": 0x2 c(4);\nc = \"z\": 0x3;\n"
                + "d = \"w\": 0x4 e(8);\ne = \"v\": 0x5 e(8) | \"u\": 0x6;\n%%\n\"%s\" = a;\n"));
    }

    @Test
    public void testFirstRuleIsUnusedWhenNoRootRuleReachesIt() throws Exception {
        Specification spec = resolve(
                "root a;\nb = \"y\": 0x2 c(8);\na = \"x\": 0x1;\nc = \"z\": 0x3;\n%%\n\"%s\" = a;\n");
        SemanticException ex = assertThrows(SemanticException.class, () -> Analyzer.detectUnusedRules(spec));
        assertEquals("Line 2: Unused rule detected: \"b\"", ex.getMessage());
    }

    // CheckSemantics

    @Test
    public void testSubruleWithoutLengthMayEndVariant() throws Exception {
        Analyzer.checkSemantics(resolve("root a;\na = \"x\": 0x1 b;\nb = \"y\": 0x2;\n%%\n\"%s\" = a;\n"));
    }

    @Test
    public void testCheckSemanticsErrors() {
        assertError("Line 2: Subrule \"b\" does not have a specified length and is not contained at the variant end",
                "root a;\na = \"x\": 0x1 b 0x2;\nb = \"y\": 0x3;\n%%\n\"%s\" = a;\n");
        assertError("Line 5: Rule \"b\" never returns a value, but is used in the disassembler",
                "root a;\na = 0x1 b;\nb = 0x2;\n%%\n\"%s\" = b;\n");
        assertError("Line 4: Format needs a value which is not optional",
                "root a;\na = \"x\": 0x1;\n%%\n\"%s\" = [a];\n");
        assertError("Line 5: Set of values \"a\" is contained in multiple disassembler formats",
                "root a;\na = \"x\": 0x1;\n%%\n\"%s\" = a;\n\"%s\" = a;\n");
        assertError("Line 6: Set of values \"a, b\" is contained in multiple disassembler formats",
                "root a;\na = \"x\": 0x1 b(8);\nb = b: b(8);\n%%\n\"%s\" = a [b];\n\"%s %s\" = a b;\n");
    }

    @Test
    public void testRepeatedOptionalValueDoesNotConflictWithItsOwnFormat() throws Exception {
        Specification spec = resolve("root a;\na = \"x\": 0x1 b(8) | \"y\": 0x2;\nb = b: b(8);\n%%\n"
                + "\"%s %X %d\" = a [b] [b];\n");
        Analyzer.checkSemantics(spec);
        assertEquals(Set.of(Set.of("a"), Set.of("a", "b")),
                Analyzer.detectUnreachableFormats(spec, AnalyzerTest::noWarning));
    }

    @Test
    public void testFormatsOverlapThroughAnyNumberOfOptionalValues() {
        assertError("Line 6: Set of values \"a, o1\" is contained in multiple disassembler formats",
                "root a;\na = \"x\": 0x1 o1(4);\n" + optionalRule(31) + "%%\n"
                        + "\"%s\" = a" + optionalValues(31) + ";\n\"%s %s\" = a o1;\n");
    }

    @Test
    public void testManyOptionalValuesAreCheckedWithoutListingTheirCombinations() throws Exception {
        Specification spec = resolve("root a;\na = \"x\": 0x1 o1(4) | \"y\": 0x2;\n" + optionalRule(64) + "%%\n"
                + "\"%s\" = a" + optionalValues(64) + ";\n");
        Analyzer.checkSemantics(spec);
        assertEquals(Set.of(Set.of("a"), Set.of("a", "o1")),
                Analyzer.detectUnreachableFormats(spec, AnalyzerTest::noWarning));
    }

    // DetectUnreachableFormats

    @Test
    public void testReachableCombinationsOfNestedVariants() throws Exception {
        assertReachable("a = \"bd\": b(4) d(4) | \"e\": e(4) | c(8) | \"k\": k(4) h(4);\n"
                        + "b = b: b(4);\nc = \"fg\": f(4) g(4);\nd = d: d(4);\ne = e: e(4);\nf = f: f(4);\ng = g: g(4);\n"
                        + "h = \"i\": i(4) | \"j\": j(4);\ni = i: i(4);\nj = j: j(4);\nk = \"f\": f(4) | \"g\": g(4);\n",
                Set.of("a", "b", "d"), Set.of("a", "e"), Set.of("c", "f", "g"),
                Set.of("a", "k", "f", "h", "i"), Set.of("a", "k", "f", "h", "j"),
                Set.of("a", "k", "g", "h", "i"), Set.of("a", "k", "g", "h", "j"));
    }

    @Test
    public void testRepeatedInvocationsCanChooseDifferentVariants() throws Exception {
        assertReachable("a = \"a\": b(4) b(4);\nb = c(4) | d(4);\nc = \"c\": 0x1;\nd = \"d\": 0x2;\n",
                Set.of("a", "c"), Set.of("a", "d"), Set.of("a", "c", "d"));
    }

    @Test
    public void testReturnedSubruleAddsNoInvocation() throws Exception {
        assertReachable("a = c: b(4) c(8);\nb = \"b\": 0x1;\n", Set.of("a", "b"));
    }

    @Test
    public void testSubruleWithoutReturningVariantsKeepsParentKeys() throws Exception {
        assertReachable("a = \"a\": b(4);\nb = 0x1 | 0x2;\n", Set.of("a"));
    }

    @Test
    public void testNonReturningRulesPassNestedKeysThrough() throws Exception {
        assertReachable("a = b(4) c(4);\nb = b: b(4);\nc = d(4);\nd = \"d\": 0x1;\n", Set.of("b", "d"));
    }

    @Test
    public void testCombiningReturningAndNonReturningVariant() throws Exception {
        assertReachable("a = b(8) f(4);\nb = e(4) | \"bb\": c(4) d(4);\nc = \"c\": 0x1;\nd = \"d\": 0x2;\n"
                        + "e = \"e\": 0x3;\nf = \"f\": 0x4;\n",
                Set.of("e", "f"), Set.of("b", "c", "d", "f"));
    }

    @Test
    public void testInvocationNameIsTheKey() throws Exception {
        assertReachable("a = \"a\": b2(4);\nb, b2 = \"b\": 0x1;\n", Set.of("a", "b2"));
    }

    @Test
    public void testPlainAndNestedVariantsAreSeparateCombinations() throws Exception {
        assertReachable("a = \"a\": 0x1 | b(4);\nb = \"b\": c(4) | \"c\": 0x2;\nc = c: c(4);\n",
                Set.of("a"), Set.of("b", "c"), Set.of("b"));
    }

    @Test
    public void testRecursiveRulesReachFixedPoint() throws Exception {
        assertReachable("i = \"a\": 0x1 i | \"b\": 0x2 x(4);\nx = x: x(4);\n", Set.of("i", "x"));
    }

    @Test
    public void testFormatMatchingCombinationInAnyOrderIsReachable() throws Exception {
        Specification spec = resolve("root a;\na = \"a\": b(4) c(4);\nb = \"b\": 0x1;\nc = \"c\": 0x2;\n%%\n\"%s\" = a c b;\n");
        assertEquals(Set.of(Set.of("a", "b", "c")), Analyzer.detectUnreachableFormats(spec, AnalyzerTest::noWarning));
    }

    @Test
    public void testFormatMatchingPartialCombinationIsUnreachable() {
        assertError("Unreachable formats: [[a, b]]",
                "root a;\na = \"a\": b(4) c(4);\nb = \"b\": 0x1;\nc = \"c\": 0x2;\n%%\n\"%s\" = a b;\n\"%s\" = a b c;\n");
    }

    @Test
    public void testOptionalValueKeepsFormatReachableWithoutIt() throws Exception {
        Specification spec = resolve("root a;\na = \"a\": 0x1;\nb = \"b\": 0x2;\n%%\n\"%s\" = a [b];\n");
        assertEquals(Set.of(Set.of("a")), Analyzer.detectUnreachableFormats(spec, AnalyzerTest::noWarning));
    }

    @Test
    public void testFormatIsUnreachableWhenNoOptionalCombinationIsReachable() {
        assertError("Unreachable formats: [[a, b]]",
                "root a;\na = \"a\": 0x1;\nb = \"b\": 0x2;\n%%\n\"%s\" = [a] b;\n");
    }

    @Test
    public void testUncoveredCombinationsAreReportedSorted() throws Exception {
        Specification spec = resolve("root a;\na = \"x\": 0x1 b(8) | \"y\": 0x2 | \"z\": 0x3 c(4);\nb = b: b(8);\n"
                + "c = c: c(4);\n%%\n\"%s\" = a;\n");
        List<String> warnings = new ArrayList<>();
        Analyzer.detectUnreachableFormats(spec, warnings::add);
        assertEquals(List.of("No disassembly format covers decoded field combinations [a, b], [a, c]. Add matching"
                + " formats in the disassembler section. Generation will continue."), warnings);
    }

    /**
     * Returns one rule named o1 to o{count}.
     */
    private static String optionalRule(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> "o" + i)
                .collect(Collectors.joining(", ", "", " = \"o\": 0x1;\n"));
    }

    private static String optionalValues(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(i -> " [o" + i + "]").collect(Collectors.joining());
    }

    private static void noWarning(String message) {
        fail("Unexpected warning: " + message);
    }

    /**
     * Declares the first rule as root and adds one format matching the first expected combination.
     */
    @SafeVarargs
    private static void assertReachable(String rules, Set<String>... expected) throws Exception {
        String root = rules.substring(0, rules.indexOf(' '));
        Specification spec = resolve("root " + root + ";\n" + rules + "%%\n\"%s\" = "
                + String.join(" ", expected[0]) + ";\n");
        assertEquals(Set.of(expected), Analyzer.detectUnreachableFormats(spec, message -> { }));
    }

    /**
     * Runs the analysis phases except unused rule detection and expects the given error.
     */
    private static void assertError(String message, String text) {
        try {
            Specification spec = parse(text);
            Analyzer.resolveNames(spec);
            Analyzer.detectRootRules(spec);
            Analyzer.checkSemantics(spec);
            Analyzer.detectUnreachableFormats(spec, warning -> { });
            fail("Expected error: " + message);
        } catch (SemanticException ex) {
            assertEquals(message, ex.getMessage());
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }
}
