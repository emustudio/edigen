/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen;

import net.emustudio.edigen.nodes.*;

import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Semantic analysis of a parsed specification: name resolution, root and unused rule detection,
 * consistency checks, and disassembler format reachability.
 */
final class Analyzer {

    private Analyzer() {
    }

    /**
     * Links subrules and variant return values to rules. A subrule with a length that names no rule gets an
     * implicit rule returning its bits; implicit rules are appended to the decoder.
     */
    static void resolveNames(Specification specification) throws SemanticException {
        Decoder decoder = specification.getDecoder();
        List<Rule> declared = decoder.getChildren(Rule.class);
        Map<String, Rule> rules = new HashMap<>();
        Set<String> fields = new HashSet<>();
        for (Rule rule : declared) {
            for (String name : rule.getNames()) {
                if (rules.putIfAbsent(name, rule) != null) {
                    throw new SemanticException("Rule \"" + name + "\" is defined multiple times", rule);
                }
                String field = Rule.fieldName(name);
                if (!fields.add(field)) {
                    throw new SemanticException("Rule field \"" + field + "\" is generated multiple times", rule);
                }
            }
        }

        Map<String, Integer> implicitLengths = new HashMap<>();
        for (Rule rule : declared) {
            for (Variant variant : rule.getChildren(Variant.class)) {
                resolveVariant(variant, rules, implicitLengths, decoder);
            }
        }

        for (Format format : specification.getDisassembler().getChildren(Format.class)) {
            for (Value value : format.getChildren(Value.class)) {
                if (!rules.containsKey(value.getName())) {
                    throw new SemanticException("Disassembler value \"" + value.getName()
                            + "\" refers to a nonexistent rule", value);
                }
            }
        }
    }

    private static void resolveVariant(Variant variant, Map<String, Rule> rules, Map<String, Integer> implicitLengths,
                                       Decoder decoder) throws SemanticException {
        String returnedName = variant.getReturnSubrule() == null ? null : variant.getReturnSubrule().getName();
        Subrule returned = null;
        for (Subrule subrule : variant.getChildren(Subrule.class)) {
            if (subrule.getLength() == null || !subrule.getName().equals(returnedName)) {
                subrule.setRule(resolveRule(subrule, rules, implicitLengths, decoder));
            } else if (returned == null) {
                returned = subrule;
            } else {
                throw new SemanticException("Subrule \"" + returnedName
                        + "\" is present multiple times in a variant which returns it", subrule);
            }
        }
        if (returnedName != null) {
            if (returned == null) {
                throw new SemanticException("Variant returns nonexistent subrule \"" + returnedName + '"', variant);
            }
            variant.setReturnSubrule(returned);
        }
    }

    private static Rule resolveRule(Subrule subrule, Map<String, Rule> rules, Map<String, Integer> implicitLengths,
                                    Decoder decoder) throws SemanticException {
        String name = subrule.getName();
        Integer length = subrule.getLength();
        Rule rule = rules.get(name);
        if (rule == null) {
            if (length == null) {
                throw new SemanticException("Subrule \"" + name + "\" refers to a nonexistent rule", subrule);
            }
            rule = implicitRule(name, length);
            rules.put(name, rule);
            implicitLengths.put(name, length);
            decoder.addChild(rule);
        } else if (length != null && !length.equals(implicitLengths.getOrDefault(name, length))) {
            throw new SemanticException("Implicit subrule \"" + name + "\" is used with lengths "
                    + implicitLengths.get(name) + " and " + length, subrule);
        }
        return rule;
    }

    /**
     * Creates a rule returning its bits. Pre-patterns stay with each reference: the parent mask checks them, and one
     * implicit rule serves all references.
     */
    private static Rule implicitRule(String name, int length) {
        Subrule bits = new Subrule("arg", length, null);
        Variant variant = new Variant();
        variant.addChild(bits);
        variant.setReturnSubrule(bits);
        Rule rule = new Rule(List.of(name));
        rule.addChild(variant);
        return rule;
    }

    /**
     * Marks the declared root rules and stores them in declaration order.
     */
    static void detectRootRules(Specification specification) throws SemanticException {
        Decoder decoder = specification.getDecoder();
        Set<String> undefined = new LinkedHashSet<>(decoder.getRootRuleNames());
        Map<String, Rule> rootsByName = new HashMap<>();
        for (Rule rule : decoder.getChildren(Rule.class)) {
            for (String name : rule.getNames()) {
                if (undefined.remove(name)) {
                    if (rule.isRoot()) {
                        throw new SemanticException("The rule was declared as root more than once (with another name)",
                                rule);
                    }
                    rule.setRootRuleName(name);
                    rootsByName.put(name, rule);
                }
            }
        }
        if (!undefined.isEmpty()) {
            throw new SemanticException("Root rules were not defined: " + undefined, decoder);
        }
        decoder.setRootRules(decoder.getRootRuleNames().stream().map(rootsByName::get).collect(Collectors.toList()));
    }

    /**
     * Fails on the first rule that is neither a root rule nor reachable from the first declared rule.
     */
    static void detectUnusedRules(Specification specification) throws SemanticException {
        Decoder decoder = specification.getDecoder();
        List<Rule> rules = decoder.getChildren(Rule.class);
        Set<Rule> used = new HashSet<>(decoder.getRootRules());
        markUsed(rules.get(0), used);
        for (Rule rule : rules) {
            if (!used.contains(rule)) {
                throw new SemanticException("Unused rule detected: \"" + rule.getLabel() + '"', rule);
            }
        }
    }

    private static void markUsed(Rule rule, Set<Rule> used) {
        used.add(rule);
        for (Subrule subrule : rule.getDescendants(Subrule.class)) {
            if (subrule.getRule() != null && !used.contains(subrule.getRule())) {
                markUsed(subrule.getRule(), used);
            }
        }
    }

    /**
     * Checks subrule lengths, disassembler values, and that no two formats accept the same set of values.
     */
    static void checkSemantics(Specification specification) throws SemanticException {
        List<Rule> rules = specification.getDecoder().getChildren(Rule.class);
        for (Rule rule : rules) {
            for (Variant variant : rule.getChildren(Variant.class)) {
                checkSubruleLengths(variant);
            }
        }

        Set<String> returningRules = rules.stream()
                .filter(Rule::returns)
                .flatMap(rule -> rule.getNames().stream())
                .collect(Collectors.toSet());
        List<FormatValues> earlier = new ArrayList<>();
        for (Format format : specification.getDisassembler().getChildren(Format.class)) {
            for (Value value : format.getChildren(Value.class)) {
                if (!returningRules.contains(value.getName())) {
                    throw new SemanticException("Rule \"" + value.getName() + "\" never"
                            + " returns a value, but is used in the disassembler", value);
                }
            }
            FormatValues values = new FormatValues(format);
            if (values.required.isEmpty()) {
                throw new SemanticException("Format needs a value which is not optional", format);
            }
            for (FormatValues other : earlier) {
                checkConflict(format, values, other);
            }
            earlier.add(values);
        }
    }

    private static void checkSubruleLengths(Variant variant) throws SemanticException {
        List<TreeNode> children = variant.getChildren();
        for (TreeNode child : children.subList(0, children.size() - 1)) {
            if (child instanceof Subrule && ((Subrule) child).getLength() == null) {
                throw new SemanticException("Subrule \"" + ((Subrule) child).getName() + "\" does not have"
                        + " a specified length and is not contained at the variant end", child);
            }
        }
    }

    private static void checkConflict(Format format, FormatValues values, FormatValues other)
            throws SemanticException {
        Set<String> smallestCommon = new TreeSet<>(values.required);
        smallestCommon.addAll(other.required);
        if (values.appliesTo(smallestCommon) && other.appliesTo(smallestCommon)) {
            throw new SemanticException("Set of values \"" + String.join(", ", smallestCommon)
                    + "\" is contained in multiple disassembler formats", format);
        }
    }

    /**
     * Fails if a disassembler format can never match a decoded field combination, and warns about decoded
     * combinations no format covers.
     *
     * @return the non-empty field combinations reachable from the root rules
     */
    static Set<Set<String>> detectUnreachableFormats(Specification specification, Consumer<String> warning)
            throws SemanticException {
        Set<Set<String>> reachable = reachableFieldCombinations(specification.getDecoder());

        List<FormatValues> formats = new ArrayList<>();
        Set<Set<String>> unreachable = new HashSet<>();
        for (Format format : specification.getDisassembler().getChildren(Format.class)) {
            FormatValues values = new FormatValues(format);
            formats.add(values);
            if (reachable.stream().noneMatch(values::appliesTo)) {
                unreachable.add(values.all);
            }
        }
        if (!unreachable.isEmpty()) {
            throw new SemanticException("Unreachable formats: " + unreachable, specification.getDisassembler());
        }
        String missing = reachable.stream()
                .filter(keys -> formats.stream().noneMatch(format -> format.appliesTo(keys)))
                .map(keys -> keys.stream().sorted().collect(Collectors.joining(", ", "[", "]")))
                .sorted()
                .collect(Collectors.joining(", "));
        if (!missing.isEmpty()) {
            warning.accept("No disassembly format covers decoded field combinations " + missing
                    + ". Add matching formats in the disassembler section. Generation will continue.");
        }
        return reachable;
    }

    /**
     * Computes, per (rule, name) invocation, which sets of returned field names one decoded instruction can
     * produce, iterating to the least fixed point so recursive rules terminate.
     */
    private static Set<Set<String>> reachableFieldCombinations(Decoder decoder) {
        Map<Invocation, Set<Set<String>>> keysByInvocation = new LinkedHashMap<>();
        Deque<Invocation> pending = new ArrayDeque<>();
        for (Rule root : decoder.getRootRules()) {
            pending.add(new Invocation(root, root.getRootRuleName()));
        }
        while (!pending.isEmpty()) {
            Invocation invocation = pending.poll();
            if (keysByInvocation.putIfAbsent(invocation, Set.of()) == null) {
                for (Variant variant : invocation.rule.getDescendants(Variant.class)) {
                    pending.addAll(invocations(variant));
                }
            }
        }

        boolean changed;
        do {
            changed = false;
            for (Map.Entry<Invocation, Set<Set<String>>> entry : keysByInvocation.entrySet()) {
                Set<Set<String>> keys = new HashSet<>();
                for (Variant variant : entry.getKey().rule.getDescendants(Variant.class)) {
                    keys.addAll(variantKeys(entry.getKey().name, variant, keysByInvocation));
                }
                if (!keys.equals(entry.getValue())) {
                    entry.setValue(keys);
                    changed = true;
                }
            }
        } while (changed);

        Set<Set<String>> reachable = new HashSet<>();
        for (Rule root : decoder.getRootRules()) {
            for (Set<String> keys : keysByInvocation.get(new Invocation(root, root.getRootRuleName()))) {
                if (!keys.isEmpty()) {
                    reachable.add(keys);
                }
            }
        }
        return reachable;
    }

    private static Set<Set<String>> variantKeys(String name, Variant variant,
                                                Map<Invocation, Set<Set<String>>> keysByInvocation) {
        Set<Set<String>> combined = Set.of(variant.returns() ? Set.of(name) : Set.of());
        for (Invocation child : invocations(variant)) {
            Set<Set<String>> childKeys = keysByInvocation.get(child);
            if (childKeys.isEmpty()) {
                return Set.of();
            }
            Set<Set<String>> next = new HashSet<>();
            for (Set<String> keys : combined) {
                for (Set<String> moreKeys : childKeys) {
                    Set<String> union = new HashSet<>(keys);
                    union.addAll(moreKeys);
                    next.add(union);
                }
            }
            combined = next;
        }
        return combined;
    }

    private static List<Invocation> invocations(Variant variant) {
        List<Invocation> invocations = new ArrayList<>();
        for (Subrule subrule : variant.getChildren(Subrule.class)) {
            if (subrule.getRule() != null) {
                invocations.add(new Invocation(subrule.getRule(), subrule.getName()));
            }
        }
        return invocations;
    }

    /**
     * The values of a disassembler format. The format applies to a set of decoded values that contains all its
     * required values and no value it does not mention. Optional values are never listed in combinations,
     * whose count would grow exponentially.
     */
    private static final class FormatValues {
        private final Set<String> required = new HashSet<>();
        private final Set<String> all;

        private FormatValues(Format format) {
            List<String> optional = new ArrayList<>();
            for (Value value : format.getChildren(Value.class)) {
                (value.isOptional() ? optional : required).add(value.getName());
            }
            all = new HashSet<>(required);
            all.addAll(optional);
        }

        private boolean appliesTo(Set<String> values) {
            return values.containsAll(required) && all.containsAll(values);
        }
    }

    /**
     * A rule invoked under a specific name; rules with several names return a different field per name.
     */
    private static final class Invocation {
        private final Rule rule;
        private final String name;

        private Invocation(Rule rule, String name) {
            this.rule = rule;
            this.name = name;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Invocation)) {
                return false;
            }
            Invocation that = (Invocation) o;
            return rule == that.rule && name.equals(that.name);
        }

        @Override
        public int hashCode() {
            return Objects.hash(rule, name);
        }
    }
}
