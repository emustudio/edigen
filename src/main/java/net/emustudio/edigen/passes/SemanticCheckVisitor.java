/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.passes;

import net.emustudio.edigen.SemanticException;
import net.emustudio.edigen.Visitor;
import net.emustudio.edigen.nodes.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * A visitor which checks for additional semantic errors (not directly related to name resolution).
 */
public class SemanticCheckVisitor extends Visitor {

    /**
     * Constructs a new semantic-check visitor.
     */
    public SemanticCheckVisitor() {
    }

    private final Set<Set<String>> formatSet = new HashSet<>();
    private final Set<String> requiredValues = new HashSet<>();
    private final List<String> optionalValues = new ArrayList<>();
    private boolean variantReturns;
    private final Set<String> returningRules = new HashSet<>();
    private Subrule subruleWithoutLength;

    /**
     * Adds the rule to the set of returning rules if one of its variants
     * return.
     *
     * @param rule the rule node
     * @throws SemanticException on semantic error
     */
    @Override
    public void visit(Rule rule) throws SemanticException {
        variantReturns = false;
        rule.acceptChildren(this);

        if (variantReturns) {
            returningRules.addAll(rule.getNames());
        }
    }

    /**
     * Sets the flag if the variant returns something and starts checking for
     * subrule errors.
     * <p>
     * The subrule without length must occur only at the end of the variant.
     *
     * @param variant the variant node
     * @throws SemanticException on subrule error
     */
    @Override
    public void visit(Variant variant) throws SemanticException {
        if (variant.returns())
            variantReturns = true;

        subruleWithoutLength = null;
        variant.acceptChildren(this);
    }

    /**
     * Checks whether a subrule without length was already defined in this
     * variant.
     *
     * @param pattern the pattern node
     * @throws SemanticException if a subrule without length was defined
     */
    @Override
    public void visit(Pattern pattern) throws SemanticException {
        checkSubruleWithoutLength();
    }

    /**
     * Checks whether a subrule without length was already defined in this
     * variant and sets the flag if this subrule does not have a specified
     * length.
     *
     * @param subrule the surule node
     * @throws SemanticException if a subrule without length was defined
     */
    @Override
    public void visit(Subrule subrule) throws SemanticException {
        checkSubruleWithoutLength();

        if (subrule.getLength() == null)
            subruleWithoutLength = subrule;
    }

    /**
     * Finds out whether the particular set of rules was not already used.
     * <p>
     * Otherwise it would be ambiguous which format to apply when the decoded
     * instruction contained this set of rules. A format with optional values
     * applies to every set of rules with or without each optional value.
     *
     * @param format the format node
     * @throws SemanticException if the set of values was used in multiple
     *                           formats, or if all values are optional
     */
    @Override
    public void visit(Format format) throws SemanticException {
        requiredValues.clear();
        optionalValues.clear();
        format.acceptChildren(this);

        if (requiredValues.isEmpty() && !optionalValues.isEmpty()) {
            throw new SemanticException("Format needs a value which is not optional", format);
        }

        for (int present = 0; present < 1 << optionalValues.size(); present++) {
            Set<String> valueSet = new HashSet<>(requiredValues);
            for (int i = 0; i < optionalValues.size(); i++) {
                if ((present & (1 << i)) != 0) {
                    valueSet.add(optionalValues.get(i));
                }
            }

            if (!formatSet.add(valueSet)) {
                throw new SemanticException("Set of values \"" + String.join(", ", new TreeSet<>(valueSet))
                        + "\" is contained in multiple disassembler formats", format);
            }
        }
    }

    /**
     * Finds out whether at least one rule's variant can return a value.
     * <p>
     * Probably only the fields for variants returning a value will be present
     * in the generated code, so using other variants in a disassembler would
     * cause a syntax error.
     *
     * @param value the value node
     * @throws SemanticException if the rule which this value refers to
     *                           never returns a value
     */
    @Override
    public void visit(Value value) throws SemanticException {
        if (!returningRules.contains(value.getName())) {
            throw new SemanticException("Rule \"" + value.getName() + "\" never"
                    + " returns a value, but is used in the disassembler", value);
        }
        if (value.isOptional()) {
            optionalValues.add(value.getName());
        } else {
            requiredValues.add(value.getName());
        }
    }

    /**
     * Checks whether a subrule without length was already defined in this
     * variant.
     *
     * @throws SemanticException if a subrule without length was already defined
     */
    private void checkSubruleWithoutLength() throws SemanticException {
        if (subruleWithoutLength != null) {
            String name = subruleWithoutLength.getName();
            String message = "Subrule \"" + name + "\" does not have"
                    + " a specified length and is not contained at the variant end";

            throw new SemanticException(message, subruleWithoutLength);
        }
    }
}
