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

        Map<Rule, Integer> implicitLengths = new IdentityHashMap<>();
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

    private static void resolveVariant(Variant variant, Map<String, Rule> rules, Map<Rule, Integer> implicitLengths,
                                       Decoder decoder) throws SemanticException {
        String returned = variant.getReturnSubrule() == null ? null : variant.getReturnSubrule().getName();
        Subrule found = null;
        for (Subrule subrule : variant.getChildren(Subrule.class)) {
            Integer length = subrule.getLength();
            if (length != null && subrule.getName().equals(returned)) {
                if (found != null) {
                    throw new SemanticException("Subrule \"" + returned
                            + "\" is present multiple times in a variant which returns it", subrule);
                }
                found = subrule;
                continue;
            }
            Rule rule = rules.get(subrule.getName());
            if (rule == null && length == null) {
                throw new SemanticException("Subrule \"" + subrule.getName() + "\" refers to a nonexistent rule",
                        subrule);
            }
            if (rule == null) {
                // Pre-patterns stay with each reference: the parent mask checks them, and one implicit rule serves all references.
                rule = new Rule(List.of(subrule.getName()));
                Variant implicit = new Variant();
                Subrule bits = new Subrule("arg", length, null);
                implicit.addChild(bits);
                implicit.setReturnSubrule(bits);
                rule.addChild(implicit);
                rules.put(subrule.getName(), rule);
                implicitLengths.put(rule, length);
                decoder.addChild(rule);
            } else {
                Integer implicitLength = implicitLengths.get(rule);
                if (implicitLength != null && length != null && !implicitLength.equals(length)) {
                    throw new SemanticException("Implicit subrule \"" + subrule.getName() + "\" is used with lengths "
                            + implicitLength + " and " + length, subrule);
                }
            }
            subrule.setRule(rule);
        }
        if (returned != null) {
            if (found == null) {
                throw new SemanticException("Variant returns nonexistent subrule \"" + returned + '"', variant);
            }
            variant.setReturnSubrule(found);
        }
    }

    /**
     * Marks the declared root rules and stores them in declaration order.
     */
    static void detectRootRules(Specification specification) throws SemanticException {
        Decoder decoder = specification.getDecoder();
        Set<String> undefined = new LinkedHashSet<>(decoder.getRootRuleNames());
        Map<String, Rule> rootsByName = new HashMap<>();
        Set<String> rootNames = new HashSet<>();
        for (Rule rule : decoder.getChildren(Rule.class)) {
            for (String name : rule.getNames()) {
                if (rootNames.contains(name)) {
                    throw new SemanticException("The rule was declared as root more than once (with another name)",
                            rule);
                }
                if (undefined.remove(name)) {
                    rule.setRootRuleName(name);
                    rootsByName.put(name, rule);
                    rootNames.addAll(rule.getNames());
                }
            }
        }
        if (!undefined.isEmpty()) {
            throw new SemanticException("Root rules were not defined: " + undefined, decoder);
        }
        List<Rule> rootRules = new ArrayList<>();
        for (String name : decoder.getRootRuleNames()) {
            rootRules.add(rootsByName.get(name));
        }
        decoder.setRootRules(rootRules);
    }

    /**
     * Fails on the first rule that is neither a root rule nor reachable from the first declared rule.
     */
    static void detectUnusedRules(Specification specification) throws SemanticException {
        Decoder decoder = specification.getDecoder();
        List<Rule> rules = decoder.getChildren(Rule.class);
        Set<String> used = new HashSet<>(decoder.getRootRuleNames());
        markUsed(rules.get(0), used);
        for (Rule rule : rules) {
            if (isUnused(rule, used)) {
                throw new SemanticException("Unused rule detected: \"" + rule.getLabel() + '"', rule);
            }
        }
    }

    private static void markUsed(Rule rule, Set<String> used) {
        used.addAll(rule.getNames());
        for (Variant variant : rule.getChildren(Variant.class)) {
            for (Subrule subrule : variant.getChildren(Subrule.class)) {
                if (subrule.getRule() != null && isUnused(subrule.getRule(), used)) {
                    markUsed(subrule.getRule(), used);
                }
            }
        }
    }

    private static boolean isUnused(Rule rule, Set<String> used) {
        return Collections.disjoint(rule.getNames(), used);
    }

    /**
     * Checks subrule lengths, disassembler values, and that no two formats accept the same set of values.
     */
    static void checkSemantics(Specification specification) throws SemanticException {
        Set<String> returningRules = new HashSet<>();
        for (Rule rule : specification.getDecoder().getChildren(Rule.class)) {
            boolean returns = false;
            for (Variant variant : rule.getChildren(Variant.class)) {
                returns |= variant.returns();
                Subrule unbounded = null;
                for (TreeNode child : variant.getChildren()) {
                    if (unbounded != null) {
                        throw new SemanticException("Subrule \"" + unbounded.getName() + "\" does not have"
                                + " a specified length and is not contained at the variant end", unbounded);
                    }
                    if (child instanceof Subrule && ((Subrule) child).getLength() == null) {
                        unbounded = (Subrule) child;
                    }
                }
            }
            if (returns) {
                returningRules.addAll(rule.getNames());
            }
        }

        Set<Set<String>> valueSets = new HashSet<>();
        for (Format format : specification.getDisassembler().getChildren(Format.class)) {
            Set<String> required = new HashSet<>();
            List<String> optional = new ArrayList<>();
            for (Value value : format.getChildren(Value.class)) {
                if (!returningRules.contains(value.getName())) {
                    throw new SemanticException("Rule \"" + value.getName() + "\" never"
                            + " returns a value, but is used in the disassembler", value);
                }
                (value.isOptional() ? optional : required).add(value.getName());
            }
            if (required.isEmpty() && !optional.isEmpty()) {
                throw new SemanticException("Format needs a value which is not optional", format);
            }
            for (Set<String> valueSet : expandOptional(required, optional)) {
                if (!valueSets.add(valueSet)) {
                    throw new SemanticException("Set of values \"" + String.join(", ", new TreeSet<>(valueSet))
                            + "\" is contained in multiple disassembler formats", format);
                }
            }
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

        // every format's full key set, mapped to the key sets it applies to with or without its optional values
        Map<Set<String>, Set<Set<String>>> formats = new HashMap<>();
        for (Format format : specification.getDisassembler().getChildren(Format.class)) {
            Set<String> required = new HashSet<>();
            List<String> optional = new ArrayList<>();
            for (Value value : format.getChildren(Value.class)) {
                (value.isOptional() ? optional : required).add(value.getName());
            }
            Set<Set<String>> keySets = new HashSet<>();
            for (Set<String> keys : expandOptional(required, optional)) {
                if (!keys.isEmpty()) {
                    keySets.add(keys);
                }
            }
            if (!keySets.isEmpty()) {
                Set<String> allKeys = new HashSet<>(required);
                allKeys.addAll(optional);
                formats.computeIfAbsent(allKeys, keys -> new HashSet<>()).addAll(keySets);
            }
        }

        Set<Set<String>> unreachable = new HashSet<>();
        Set<Set<String>> covered = new HashSet<>();
        for (Map.Entry<Set<String>, Set<Set<String>>> format : formats.entrySet()) {
            if (Collections.disjoint(format.getValue(), reachable)) {
                unreachable.add(format.getKey());
            }
            covered.addAll(format.getValue());
        }
        if (!unreachable.isEmpty()) {
            throw new SemanticException("Unreachable formats: " + unreachable, specification.getDisassembler());
        }
        String missing = reachable.stream()
                .filter(keys -> !covered.contains(keys))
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
     * Returns the required values combined with every subset of the optional values.
     */
    private static List<Set<String>> expandOptional(Set<String> required, List<String> optional) {
        List<Set<String>> result = new ArrayList<>();
        for (int present = 0; present < 1 << optional.size(); present++) {
            Set<String> values = new HashSet<>(required);
            for (int i = 0; i < optional.size(); i++) {
                if ((present & (1 << i)) != 0) {
                    values.add(optional.get(i));
                }
            }
            result.add(values);
        }
        return result;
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
            return 31 * System.identityHashCode(rule) + name.hashCode();
        }
    }
}
