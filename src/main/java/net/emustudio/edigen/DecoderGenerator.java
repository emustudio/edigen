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
            "reverse_bytes", ".reverseBytes()",
            "bit_reverse", ".reverseBits()",
            "absolute", ".absolute()",
            "shift_left", ".shiftLeft()",
            "shift_right", ".shiftRight()");

    private final StringBuilder code = new StringBuilder();
    private int indent;
    private Rule currentRule;
    private Rule ruleToTry;
    private boolean isDefaultCase;
    private boolean unitWasRead;
    private int unitLastStart;
    private int unitLastLength;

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
        template.setVariable("disasm_parameters", parameters(specification.getDisassembler()));
    }

    private static String invocation(Rule rule, String start, String name) {
        String field = rule.getNames().size() == 1 ? "" : ", " + Rule.fieldName(name);
        return rule.getNames().get(0) + "(" + start + field + ")";
    }

    private static String startExpression(int offset) {
        return offset == 0 ? "start" : "start + " + offset;
    }

    private static String fields(Decoder decoder) {
        Set<String> fields = new LinkedHashSet<>();
        for (Rule rule : decoder.getChildren(Rule.class)) {
            if (rule.getDescendants(Variant.class).stream().anyMatch(Variant::returns)) {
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

    private static String formats(Disassembler disassembler) {
        StringBuilder result = new StringBuilder();
        List<Format> formats = disassembler.getChildren(Format.class);
        for (int i = 0; i < formats.size(); i++) {
            result.append('"').append(formats.get(i).getFormatString()).append('"')
                    .append(i < formats.size() - 1 ? ", " : "").append(NL);
        }
        return result.toString();
    }

    private static String parameters(Disassembler disassembler) throws SemanticException {
        StringJoiner result = new StringJoiner("," + NL);
        for (Format format : disassembler.getChildren(Format.class)) {
            StringJoiner values = new StringJoiner("," + NL + " ", "{", "}");
            for (Value value : format.getChildren(Value.class)) {
                StringBuilder operations = new StringBuilder();
                for (String strategy : value.getStrategies()) {
                    String operation = BIT_OPERATIONS.get(strategy);
                    if (operation == null) {
                        throw new SemanticException("Unknown disassembler strategy: " + strategy, value);
                    }
                    operations.append(operation);
                }
                values.add("new Parameter(" + Rule.fieldName(value.getName()) + ", BitOperations.builder()"
                        + operations + (value.isOptional() ? ", true" : "") + ")");
            }
            result.add(values.toString());
        }
        return result.toString();
    }

    private String methods(Decoder decoder) throws SemanticException {
        Deque<Rule> rootRulesLeft = new ArrayDeque<>(decoder.getRootRules());
        rootRulesLeft.poll();
        for (Rule rule : decoder.getChildren(Rule.class)) {
            currentRule = rule;
            isDefaultCase = false;
            unitWasRead = false;
            ruleToTry = rule.isRoot() ? rootRulesLeft.poll() : null;
            line("private void " + rule.getNames().get(0) + "(int start"
                    + (rule.getNames().size() == 1 ? "" : ", int rule") + ") throws InvalidInstructionException {");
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
        boolean isZero = mask.getBits().containsOnly(false);
        int start = mask.getStart();
        int length = mask.getBits().getLength();
        boolean alreadyRead = unitWasRead && unitLastStart == start && unitLastLength == length;
        if (!isDefaultCase && !isZero && !alreadyRead) {
            line("unit = readBits(" + startExpression(start) + ", " + length + ");");
            line("");
            unitWasRead = true;
            unitLastStart = start;
            unitLastLength = length;
        }
        isDefaultCase = false;
        if (!isZero) {
            line("switch (unit & 0x" + mask.getBits().toHexadecimal() + ") {");
        }
        children(mask);
        if (!isZero && !isDefaultCase) {
            line("default:");
            line(ruleToTry == null ? "throw new InvalidInstructionException();"
                    : invocation(ruleToTry, "0", ruleToTry.getRootRuleName()) + ";");
        }
        if (!isZero) {
            line("}");
        }
    }

    private void pattern(Pattern pattern) throws SemanticException {
        boolean thisIsDefaultCase = pattern.getBits().getLength() == 0;
        line(thisIsDefaultCase ? "default:" : "case 0x" + pattern.getBits().toHexadecimal() + ":");
        children(pattern);
        if (!thisIsDefaultCase) {
            line("break;");
        }
        isDefaultCase = thisIsDefaultCase;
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
