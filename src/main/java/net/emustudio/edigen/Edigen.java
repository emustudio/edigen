/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen;

import net.emustudio.edigen.nodes.Specification;
import net.emustudio.edigen.parser.ParseException;
import net.emustudio.edigen.parser.Parser;
import net.emustudio.edigen.parser.TokenMgrError;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Supplier;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Generates an instruction decoder from an Edigen specification. Entry point for the command line and for
 * build tool plugins.
 */
public class Edigen {
    private static final String DEFAULT_TEMPLATE = "/Decoder.edt";
    private static final String HELP = "Usage:\n"
            + " java -jar edigen.jar <specification> <decoder> [options...]\n"
            + "\n"
            + " <specification> - File containing the description of instructions\n"
            + " <decoder> - Resulting instruction decoder package + class name\n"
            + "\n"
            + "Supported options:\n"
            + " -d               Enable debug mode\n"
            + " -iu              Ignore unused rules\n"
            + " -do <directory>  Write generated decoder file to <directory>\n"
            + " -dt <template>   Use <template> for decoder instead of the default one\n";

    private final GenerationLog log;

    /**
     * Constructs an invocation using the caller's logger.
     *
     * @param log receives progress, warnings and lazy debug messages
     */
    public Edigen(GenerationLog log) {
        this.log = log;
    }

    /**
     * The command line entry point. Prints help on usage errors and exits with status 1 on failure.
     *
     * @param args the command line arguments
     */
    public static void main(String[] args) {
        try {
            new Edigen(new ConsoleLog(System.err, Arrays.asList(args).contains("-d"))).run(args);
        } catch (UsageException ex) {
            if (args.length != 0) {
                System.err.println("ERROR " + ex.getMessage());
            }
            System.out.print(HELP);
            if (args.length != 0) {
                System.exit(1);
            }
        } catch (IOException | ParseException | SemanticException ex) {
            System.err.println("ERROR " + ex.getMessage());
            System.exit(1);
        }
    }

    /**
     * Generates a decoder without calling System.exit(); used by build tool plugins.
     *
     * @param args the command line arguments
     * @throws UsageException    when the arguments are invalid
     * @throws IOException       when an I/O error occurs
     * @throws ParseException    when the specification cannot be parsed
     * @throws SemanticException when the specification is semantically invalid
     */
    public void run(String[] args) throws UsageException, IOException, ParseException, SemanticException {
        Options options = new Options(args);
        long start = System.nanoTime();
        Path source = Path.of(options.specification).toAbsolutePath();
        log.info("Generating decoder from " + source);
        Specification specification = parse(source);
        analyze(specification, source, options);
        generate(specification, options);
        log.info("Generation completed in " + elapsedMillis(start) + " ms");
    }

    private Specification parse(Path source) throws IOException, ParseException {
        long start = System.nanoTime();
        Specification specification;
        try (BufferedReader input = new BufferedReader(new FileReader(source.toFile()))) {
            specification = new Parser(input).parse();
        } catch (IOException ex) {
            throw new IOException("Cannot read specification " + source + ": " + ex.getMessage(), ex);
        } catch (ParseException | TokenMgrError ex) {
            ParseException contextual = new ParseException(
                    "Cannot parse specification " + source + ": " + ex.getMessage());
            contextual.initCause(ex);
            throw contextual;
        }
        log.debug(() -> "Parsed " + source + " in " + elapsedMillis(start) + " ms");
        return specification;
    }

    private void analyze(Specification specification, Path source, Options options) throws SemanticException {
        Map<String, Phase> phases = new LinkedHashMap<>();
        phases.put("ResolveNames", Analyzer::resolveNames);
        phases.put("DetectRootRules", Analyzer::detectRootRules);
        if (!options.ignoreUnusedRules) {
            phases.put("DetectUnusedRules", Analyzer::detectUnusedRules);
        }
        phases.put("CheckSemantics", Analyzer::checkSemantics);
        phases.put("InferPrePatterns", DecisionTree::inferPrePatterns);
        phases.put("BuildDecisionTree", DecisionTree::build);
        phases.put("DetectAmbiguity", DecisionTree::detectAmbiguity);
        phases.put("SimplifyDecisionTree", DecisionTree::simplify);
        phases.put("DetectUnreachableFormats", spec ->
                Analyzer.detectUnreachableFormats(spec, message -> log.warn(source + ": " + message)));

        for (Map.Entry<String, Phase> phase : phases.entrySet()) {
            String name = phase.getKey();
            log.debug(() -> "Running transformation " + name);
            long start = System.nanoTime();
            try {
                phase.getValue().run(specification);
            } catch (SemanticException ex) {
                throw new SemanticException(source + ": Transformation " + name + " failed", ex);
            }
            log.debug(() -> "Completed transformation " + name + " in " + elapsedMillis(start) + " ms");
            if (options.debug) {
                log.debug(() -> "AST after " + name + ":\n" + dump(specification));
            }
        }
    }

    private static String dump(Specification specification) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PrintStream stream = new PrintStream(bytes, false, UTF_8)) {
            specification.dump(stream);
        }
        return bytes.toString(UTF_8);
    }

    private void generate(Specification specification, Options options) throws IOException, SemanticException {
        String name = options.decoderName;
        int dot = name.lastIndexOf('.');
        String packageName = dot == -1 ? "edigen.cpu" : name.substring(0, dot);
        String className = name.substring(dot + 1);
        Path output = (options.outputDirectory == null ? Path.of(className + ".java")
                : Path.of(options.outputDirectory, className + ".java")).toAbsolutePath();
        String templateDescription = options.template == null
                ? "bundled template " + DEFAULT_TEMPLATE
                : "custom template " + Path.of(options.template).toAbsolutePath();
        log.debug(() -> "Generating " + name + " using " + templateDescription);

        BufferedReader templateReader = openTemplate(options.template);
        try (BufferedReader input = templateReader;
             BufferedWriter writer = new BufferedWriter(new FileWriter(output.toFile()))) {
            Template template = new Template(input, writer);
            DecoderGenerator.fill(template, specification, packageName, className);
            template.write();
        } catch (IOException ex) {
            throw new IOException("Cannot generate decoder " + name + " at " + output
                    + " using " + templateDescription + ": " + ex.getMessage(), ex);
        } catch (SemanticException ex) {
            throw new SemanticException("Cannot generate decoder " + name + " at " + output, ex);
        }
        log.info("Wrote decoder " + name + " to " + output);
    }

    private static BufferedReader openTemplate(String customTemplate) throws IOException {
        if (customTemplate == null) {
            return new BufferedReader(new InputStreamReader(
                    Objects.requireNonNull(Edigen.class.getResourceAsStream(DEFAULT_TEMPLATE)), UTF_8));
        }
        try {
            return Files.newBufferedReader(Path.of(customTemplate), UTF_8);
        } catch (IOException ex) {
            throw new IOException("Cannot read decoder template " + Path.of(customTemplate).toAbsolutePath()
                    + ": " + ex.getMessage(), ex);
        }
    }

    private static long elapsedMillis(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }

    @FunctionalInterface
    private interface Phase {
        void run(Specification specification) throws SemanticException;
    }

    /**
     * Parsed command line arguments.
     */
    private static final class Options {
        private String specification;
        private String decoderName;
        private boolean debug;
        private boolean ignoreUnusedRules;
        private String outputDirectory;
        private String template;

        private Options(String[] args) throws UsageException {
            List<String> positional = new ArrayList<>();
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                if (!arg.startsWith("-")) {
                    if (positional.size() == 2) {
                        throw new UsageException("Too many arguments given");
                    }
                    positional.add(arg);
                } else if (arg.equals("-d")) {
                    debug = true;
                } else if (arg.equals("-iu")) {
                    ignoreUnusedRules = true;
                } else if (arg.equals("-do") || arg.equals("-dt")) {
                    if (i + 1 == args.length || args[i + 1].startsWith("-")) {
                        throw new UsageException("Option \"" + arg + "\" does not have a value");
                    }
                    String value = args[++i];
                    if (arg.equals("-do")) {
                        outputDirectory = value;
                    } else {
                        template = value;
                    }
                } else {
                    throw new UsageException("Unknown option \"" + arg + "\"");
                }
            }
            if (positional.size() < 2) {
                throw new UsageException("Too few arguments given");
            }
            specification = positional.get(0);
            decoderName = positional.get(1);
        }
    }

    /**
     * Thrown when the command line arguments are invalid.
     */
    public static final class UsageException extends Exception {
        private static final long serialVersionUID = 1L;

        UsageException(String message) {
            super(message);
        }
    }

    /**
     * Writes prefixed log lines to a stream; debug messages only when enabled.
     */
    static final class ConsoleLog implements GenerationLog {
        private final PrintStream output;
        private final boolean debug;

        ConsoleLog(PrintStream output, boolean debug) {
            this.output = output;
            this.debug = debug;
        }

        @Override
        public void info(String message) {
            output.println("INFO  " + message);
        }

        @Override
        public void warn(String message) {
            output.println("WARN  " + message);
        }

        @Override
        public void debug(Supplier<String> message) {
            if (debug) {
                output.println("DEBUG " + message.get());
            }
        }
    }
}
