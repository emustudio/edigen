/* SPDX-FileCopyrightText: 2026 Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen;

import org.junit.Test;

import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class EdigenTest {

    @Test
    public void testInvalidArgumentsAreRejectedBeforeReadingSpecification() {
        assertUsageError("Too few arguments given");
        assertUsageError("Too few arguments given", "spec.eds", "-d", "-iu");
        assertUsageError("Too many arguments given", "spec.eds", "a.B", "extra");
        assertUsageError("Unknown option \"-x\"", "spec.eds", "a.B", "-x");
        assertUsageError("Option \"-do\" does not have a value", "spec.eds", "a.B", "-do");
        assertUsageError("Option \"-dt\" does not have a value", "spec.eds", "a.B", "-dt", "-d");
        assertUsageError("Unknown option \"-x\"", "-x", "spec.eds", "a.B", "extra");
    }

    private static void assertUsageError(String message, String... args) {
        Edigen edigen = new Edigen(new GenerationLog() {
            @Override
            public void info(String text) {
                throw new AssertionError("Generation started: " + text);
            }

            @Override
            public void warn(String text) {
                throw new AssertionError(text);
            }

            @Override
            public void debug(Supplier<String> text) {
                throw new AssertionError(text.get());
            }
        });
        Edigen.UsageException ex = assertThrows(Edigen.UsageException.class, () -> edigen.run(args));
        assertEquals(message, ex.getMessage());
    }
}
