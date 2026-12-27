/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A text template with variables written as <code>%name%</code>.
 *
 * <p>A variable alone on its line is a <em>block</em> variable: every line of its value gets the indentation of
 * the variable, so multi-line source code stays aligned. Any other variable is <em>inline</em> and is replaced by
 * its value as-is. Variables without a value are left unmodified.</p>
 */
final class Template {
    private static final String NAME = "([A-Za-z_]\\w*)";
    private static final Pattern VARIABLE_NAME = Pattern.compile(NAME);
    private static final Pattern INLINE_VARIABLE = Pattern.compile("%" + NAME + "%");
    private static final Pattern BLOCK_VARIABLE = Pattern.compile("(\\s*)%" + NAME + "%\\s*");
    private static final Pattern LINE_START = Pattern.compile("^", Pattern.MULTILINE);

    private final BufferedReader template;
    private final BufferedWriter output;
    private final Map<String, String> variables = new HashMap<>();

    /**
     * Creates a template.
     *
     * @param template the template text
     * @param output   the writer to write the result to
     */
    Template(BufferedReader template, BufferedWriter output) {
        this.template = template;
        this.output = output;
    }

    /**
     * Sets a value of a variable.
     *
     * @param name  the variable name; letters, digits and underscores, not starting with a digit
     * @param value the variable value
     * @throws IllegalArgumentException if the variable name is invalid
     */
    void setVariable(String name, String value) {
        if (!VARIABLE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid variable name");
        }
        variables.put(name, value);
    }

    /**
     * Writes the template with its variables replaced.
     *
     * @throws IOException if reading the template or writing the output fails
     */
    void write() throws IOException {
        String line;
        while ((line = template.readLine()) != null) {
            output.write(replaceVariables(line));
            output.newLine();
        }
    }

    private String replaceVariables(String line) {
        Matcher block = BLOCK_VARIABLE.matcher(line);
        if (block.matches() && variables.containsKey(block.group(2))) {
            return LINE_START.matcher(variables.get(block.group(2))).replaceAll(block.group(1));
        }
        return INLINE_VARIABLE.matcher(line).replaceAll(variable ->
                Matcher.quoteReplacement(variables.getOrDefault(variable.group(1), variable.group())));
    }
}
