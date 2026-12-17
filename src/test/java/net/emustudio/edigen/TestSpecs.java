/* SPDX-FileCopyrightText: 2026 Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen;

import net.emustudio.edigen.nodes.Rule;
import net.emustudio.edigen.nodes.Specification;
import net.emustudio.edigen.nodes.TreeNode;
import net.emustudio.edigen.parser.ParseException;
import net.emustudio.edigen.parser.Parser;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Builds specifications from source text and runs the compiler phases on them.
 */
final class TestSpecs {

    private TestSpecs() {
    }

    static Specification parse(String text) throws ParseException {
        return new Parser(new StringReader(text)).parse();
    }

    /**
     * Parses the text and links names and root rules, as every later phase expects.
     */
    static Specification resolve(String text) throws ParseException, SemanticException {
        Specification specification = parse(text);
        Analyzer.resolveNames(specification);
        Analyzer.detectRootRules(specification);
        return specification;
    }

    /**
     * Runs every phase up to and including the decision tree construction.
     */
    static Specification buildTree(String text) throws ParseException, SemanticException {
        Specification specification = resolve(text);
        Analyzer.checkSemantics(specification);
        DecisionTree.inferPrePatterns(specification);
        DecisionTree.build(specification);
        return specification;
    }

    static Rule rule(Specification specification, String name) {
        return specification.getDecoder().getChildren(Rule.class).stream()
                .filter(rule -> rule.getNames().contains(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No rule " + name));
    }

    /**
     * Returns the node's subtree, one node per line, indented by depth.
     */
    static String dump(TreeNode node) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PrintStream stream = new PrintStream(bytes, false, UTF_8)) {
            node.dump(stream);
        }
        return bytes.toString(UTF_8).replace(System.lineSeparator(), "\n").replace("---------------\n", "");
    }
}
