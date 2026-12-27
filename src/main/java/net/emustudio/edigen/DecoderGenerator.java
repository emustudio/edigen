/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen;

import net.emustudio.edigen.nodes.*;

import java.util.*;

import static net.emustudio.edigen.DecisionTree.UNIT_SIZE_BITS;

/**
 * Fills the decoder template variables from a specification whose rules were turned into decision trees.
 */
final class DecoderGenerator {
    private static final String NL = System.lineSeparator();
    private static final Map<String, String> BIT_OPERATIONS = Map.of(
            "reverse_bytes", "Bits::reverseBytes",
            "bit_reverse", "Bits::reverseBits",
            "absolute", "Bits::absolute",
            "shift_left", "Bits::shiftLeft",
            "shift_right", "Bits::shiftRight");

    private final StringBuilder code = new StringBuilder();
    private int indent;
    private Rule currentRule;
    private Rule ruleToTry;
    private String lastUnitRead;

    private DecoderGenerator() {
    }

    static void fill(Template template, Specification specification, String packageName, String className)
            throws SemanticException {
        Decoder decoder = specification.getDecoder();
        Rule rootRule = decoder.getRootRules().get(0);
        template.setVariable("auto_gen_warning", "/* Auto-generated file. Do not modify. */");
        template.setVariable("decoder_package", packageName);
        template.setVariable("decoder_class", className);
        template.setVariable("root_rule", invocation(rootRule, "0", rootRule.getRootRuleName()));
        template.setVariable("decoder_fields", fields(decoder));
        template.setVariable("decoder_methods", new DecoderGenerator().methods(decoder));
        template.setVariable("disasm_formats", formats(specification.getDisassembler()));
    }

    private static String invocation(Rule rule, String start, String name) {
        String field = takesField(rule) ? ", " + Rule.fieldName(name) : "";
        return rule.getNames().get(0) + "(" + start + field + ")";
    }

    /**
     * Checks whether the method of a rule needs to know the name it was called by, to store the returned value under it.
     */
    private static boolean takesField(Rule rule) {
        return rule.getNames().size() > 1 && rule.returns();
    }

    private static String startExpression(int offset) {
        return offset == 0 ? "start" : "start + " + offset;
    }

    private static String fields(Decoder decoder) {
        Set<String> fields = new LinkedHashSet<>();
        for (Rule rule : decoder.getChildren(Rule.class)) {
            if (rule.returns()) {
                rule.getNames().forEach(name -> fields.add(Rule.fieldName(name)));
            }
        }
        StringBuilder result = new StringBuilder();
        int number = 1;
        for (String field : fields) {
            result.append("private static final int ").append(field).append(" = ").append(number++).append(';')
                    .append(NL);
        }
        return result.toString();
    }

    private static String formats(Disassembler disassembler) throws SemanticException {
        StringJoiner formats = new StringJoiner("," + NL);
        for (Format format : disassembler.getChildren(Format.class)) {
            StringJoiner arguments = new StringJoiner("," + NL + "    ", "new MnemonicFormat(", ")");
            arguments.add('"' + format.getFormatString() + '"');
            for (Value value : format.getChildren(Value.class)) {
                arguments.add(parameter(value));
            }
            formats.add(arguments.toString());
        }
        return formats.toString();
    }

    private static String parameter(Value value) throws SemanticException {
        StringJoiner arguments = new StringJoiner(", ", "new Parameter(", ")");
        arguments.add(Rule.fieldName(value.getName())).add(String.valueOf(value.isOptional()));
        for (String strategy : value.getStrategies()) {
            String operation = BIT_OPERATIONS.get(strategy);
            if (operation == null) {
                throw new SemanticException("Unknown disassembler strategy: " + strategy, value);
            }
            arguments.add(operation);
        }
        return arguments.toString();
    }

    private String methods(Decoder decoder) throws SemanticException {
        Deque<Rule> rootRulesLeft = new ArrayDeque<>(decoder.getRootRules());
        rootRulesLeft.poll();
        for (Rule rule : decoder.getChildren(Rule.class)) {
            currentRule = rule;
            lastUnitRead = null;
            ruleToTry = rule.isRoot() ? rootRulesLeft.poll() : null;
            line("private void " + rule.getNames().get(0) + "(int start"
                    + (takesField(rule) ? ", int rule" : "") + ") throws InvalidInstructionException {");
            children(rule);
            line("}");
            line("");
        }
        return code.toString();
    }

    private void children(TreeNode node) throws SemanticException {
        for (TreeNode child : node.getChildren()) {
            if (child instanceof Mask) {
                mask((Mask) child);
            } else if (child instanceof Pattern) {
                pattern((Pattern) child);
            } else if (child instanceof Variant) {
                variant((Variant) child);
            } else {
                Subrule subrule = (Subrule) child;
                line(invocation(subrule.getRule(), startExpression(subrule.getStart()), subrule.getName()) + ";");
            }
        }
    }

    private void mask(Mask mask) throws SemanticException {
        BitSequence bits = mask.getBits();
        if (bits.containsOnly(false)) {
            children(mask);
            return;
        }
        String unitRead = "unit = readBits(" + startExpression(mask.getStart()) + ", " + bits.getLength() + ");";
        if (!unitRead.equals(lastUnitRead)) {
            line(unitRead);
            line("");
            lastUnitRead = unitRead;
        }
        line("switch (unit & 0x" + bits.toHexadecimal() + ") {");
        children(mask);
        if (mask.getChildren(Pattern.class).stream().noneMatch(DecoderGenerator::isDefault)) {
            line("default:");
            line(ruleToTry == null ? "throw invalidInstruction();"
                    : invocation(ruleToTry, "0", ruleToTry.getRootRuleName()) + ";");
        }
        line("}");
    }

    private void pattern(Pattern pattern) throws SemanticException {
        line(isDefault(pattern) ? "default:" : "case 0x" + pattern.getBits().toHexadecimal() + ":");
        children(pattern);
        if (!isDefault(pattern)) {
            line("break;");
        }
    }

    private static boolean isDefault(Pattern pattern) {
        return pattern.getBits().getLength() == 0;
    }

    private void variant(Variant variant) throws SemanticException {
        if (variant.returns()) {
            String field = currentRule.getNames().size() == 1 ? Rule.fieldName(currentRule.getNames().get(0)) : "rule";
            if (variant.getReturnString() != null) {
                line("addInstruction(" + field + ", \"" + variant.getReturnString() + "\");");
            } else {
                Subrule returned = variant.getReturnSubrule();
                int length = returned.getLength();
                if (length > UNIT_SIZE_BITS) {
                    throw new SemanticException(String.format("Sub-rule %s length %d is over maximum %d bits",
                            returned.getName(), length, UNIT_SIZE_BITS), variant);
                }
                line("addInstruction(" + field + ", readBits(" + startExpression(returned.getStart()) + ", "
                        + length + "), " + length + ");");
            }
        }
        children(variant);
    }

    /**
     * Appends an indented line; closing braces and labels dedent, opening braces and labels indent.
     */
    private void line(String text) {
        if (text.startsWith("}") || text.endsWith(":")) {
            indent = Math.max(0, indent - 1);
        }
        code.append("    ".repeat(indent)).append(text).append(NL);
        if (text.endsWith("{") || text.endsWith(":")) {
            indent++;
        }
    }
}
