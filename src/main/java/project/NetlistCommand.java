package project;

import com.darchan.netlist.Netlist;
import com.darchan.netlist.NetlistFormatException;
import com.darchan.netlist.NetlistReader;
import com.darchan.netlist.elaborate.Elaborator;
import com.darchan.netlist.elaborate.InvalidNetlistException;
import com.darchan.netlist.elaborate.NetlistCircuit;
import com.darchan.netlist.validate.NetlistValidator;
import com.darchan.netlist.validate.ValidationReport;
import com.darchan.physical.wave.VcdWriter;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The {@code netlist} commands of {@link App}:
 * <ul>
 *   <li>{@code netlist validate FILE [--top NAME] [--lib FILE]...}: reads and validates a netlist document, printing
 *       every finding and a summary. Exit code {@value App#OK} if there are no errors (warnings and notes are fine),
 *       {@value App#FAILED} if there are, {@value App#USAGE} for a bad command line.</li>
 *   <li>{@code netlist vcd FILE [--top NAME] --cycles N --out FILE [--inputs NAME=VALUE,...] [--clock NAME]
 *       [--timing settle|delta|sim-time] [--lib FILE]...}: simulates the top module for {@code N} clock cycles and
 *       writes every port and net, by hierarchical name, to a VCD file.</li>
 * </ul>
 * {@code --lib} adds the modules of another document (e.g. a parts library); {@code --top} defaults to the document's
 * {@code top}.
 */
final class NetlistCommand {

    static final String USAGE = "usage: netlist validate FILE [--top NAME] [--lib FILE]...\n"
            + "       netlist vcd FILE [--top NAME] --cycles N --out FILE [--inputs NAME=VALUE,...] [--clock NAME]"
            + " [--timing settle|delta|sim-time] [--lib FILE]...\n"
            + "  VALUE: a number (12, 0x0C, 0b1100), bits with z/x (0b01zx), or one value per cycle"
            + " separated by ':' (1:0:0, the last one repeats)";

    private NetlistCommand() {
    }

    static int run(String[] args, PrintStream out) {
        if (args.length < 2) {
            throw new App.UsageException("netlist needs a subcommand: validate or vcd\n" + USAGE);
        }
        return switch (args[1]) {
            case "validate" -> validate(args, out);
            case "vcd" -> vcd(args, out);
            default -> throw new App.UsageException("unknown netlist subcommand " + args[1]
                    + " (expected validate or vcd)\n" + USAGE);
        };
    }

    /** the options after {@code netlist <sub> FILE} */
    private static final class Options {
        Path file;
        String top;
        final List<Path> libs = new ArrayList<>();
        Long cycles;
        Path outFile;
        String inputs;
        String clock;
        VcdWriter.Timing timing = VcdWriter.Timing.SETTLE;
    }

    private static Options parse(String[] args, boolean simulate) {
        if (args.length < 3 || args[2].startsWith("--")) {
            throw new App.UsageException("netlist " + args[1] + " needs a FILE\n" + USAGE);
        }
        Options o = new Options();
        o.file = Path.of(args[2]);
        for (int i = 3; i < args.length; i += 2) {
            String option = args[i];
            if (!simulate && !option.equals("--top") && !option.equals("--lib")) {
                option = "";
            }
            String value = App.value(args, i, USAGE);
            switch (option) {
                case "--top" -> o.top = value;
                case "--lib" -> o.libs.add(Path.of(value));
                case "--cycles" -> o.cycles = App.number(value, "--cycles", USAGE);
                case "--out" -> o.outFile = Path.of(value);
                case "--inputs" -> o.inputs = value;
                case "--clock" -> o.clock = value;
                case "--timing" -> o.timing = timing(value);
                default -> throw new App.UsageException("unknown option " + args[i] + " for netlist " + args[1]
                        + "\n" + USAGE);
            }
        }
        return o;
    }

    private static VcdWriter.Timing timing(String text) {
        try {
            return VcdWriter.Timing.valueOf(text.toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            throw new App.UsageException("unknown timing " + text + "\n" + USAGE);
        }
    }

    /** reads the file and its libraries; a document that cannot be read is reported and gives null */
    private static Netlist load(Options o, PrintStream out) {
        try {
            Netlist n = NetlistReader.read(o.file);
            for (Path lib : o.libs) {
                n = n.withLibrary(NetlistReader.read(lib));
            }
            return n;
        } catch (NetlistFormatException e) {
            out.println(e.diagnostic());
            out.println("1 error, 0 warnings, 0 notes");
            return null;
        }
    }

    private static int validate(String[] args, PrintStream out) {
        Options o = parse(args, false);
        Netlist n = load(o, out);
        if (n == null) {
            return App.FAILED;
        }
        ValidationReport report = o.top != null ? NetlistValidator.validate(n, o.top) : NetlistValidator.validate(n);
        out.println(report);
        return report.hasErrors() ? App.FAILED : App.OK;
    }

    private static int vcd(String[] args, PrintStream out) {
        Options o = parse(args, true);
        if (o.cycles == null || o.outFile == null) {
            throw new App.UsageException("netlist vcd needs --cycles and --out\n" + USAGE);
        }
        Netlist n = load(o, out);
        if (n == null) {
            return App.FAILED;
        }
        String top = o.top != null ? o.top : n.top().orElseThrow(() -> new App.UsageException(
                "the document names no top module; choose one with --top\n" + USAGE));
        NetlistCircuit c;
        try {
            c = Elaborator.elaborate(n, top);
        } catch (InvalidNetlistException e) {
            out.println(e.report());
            return App.FAILED;
        }
        Map<String, String[]> stimulus = stimulus(o.inputs, c);
        String clock = o.clock;
        if (clock == null && c.clocks().size() > 1) {
            throw new App.UsageException(top + " has several clocks " + c.clocks() + "; choose one with --clock\n"
                    + USAGE);
        }
        if (clock == null && !c.clocks().isEmpty()) {
            clock = c.clocks().get(0);
        }
        if (clock != null && !c.clocks().contains(clock)) {
            throw new App.UsageException(clock + " is not a clock of " + top + " (clocks: "
                    + (c.clocks().isEmpty() ? "none" : String.join(", ", c.clocks()))
                    + "; a clock is a 1-bit input wired straight to flip-flop clock pins)\n" + USAGE);
        }
        apply(c, stimulus, 0);
        c.settle();
        try (VcdWriter w = VcdWriter.builder(c.probes()).timing(o.timing).open(o.outFile)) {
            for (long cycle = 0; cycle < o.cycles; cycle++) {
                apply(c, stimulus, cycle);
                if (clock != null) {
                    c.tick(clock);
                } else {
                    c.settle();
                }
            }
        }
        out.println("wrote " + o.outFile + ": " + o.cycles + (o.cycles == 1 ? " cycle" : " cycles")
                + (clock != null ? " of clock " + clock : " (no clock: inputs applied and settled once per cycle)")
                + ", " + c.probes().probes().size() + " signals under scope " + c.root());
        ValidationReport report = NetlistValidator.validate(n, top);
        if (!report.diagnostics().isEmpty()) {
            out.println(report);
        }
        return App.OK;
    }

    /** {@code a=5,we=1:0} as per-cycle value lists, checked against the circuit's inputs */
    private static Map<String, String[]> stimulus(String text, NetlistCircuit c) {
        Map<String, String[]> values = new LinkedHashMap<>();
        if (text == null || text.isEmpty()) {
            return values;
        }
        for (String item : text.split(",")) {
            int eq = item.indexOf('=');
            if (eq <= 0 || eq == item.length() - 1) {
                throw new App.UsageException("--inputs takes NAME=VALUE items separated by commas: " + item + "\n"
                        + USAGE);
            }
            String name = item.substring(0, eq).trim();
            if (!c.inputs().contains(name) && !c.inouts().contains(name)) {
                throw new App.UsageException("--inputs: " + c.top().name() + " has no input " + name + " (inputs: "
                        + String.join(", ", c.inputs()) + (c.clocks().isEmpty() ? "" : "; clocks are ticked, not set: "
                        + String.join(", ", c.clocks())) + ")\n" + USAGE);
            }
            String[] seq = item.substring(eq + 1).trim().split(":", -1);
            for (String v : seq) {
                set(c, name, v); // validate every value now
            }
            values.put(name, seq);
        }
        return values;
    }

    private static void apply(NetlistCircuit c, Map<String, String[]> stimulus, long cycle) {
        for (Map.Entry<String, String[]> e : stimulus.entrySet()) {
            String[] seq = e.getValue();
            set(c, e.getKey(), seq[(int) Math.min(cycle, seq.length - 1)]);
        }
    }

    private static void set(NetlistCircuit c, String port, String value) {
        String v = value.trim().replace("_", "").toLowerCase(Locale.ROOT);
        try {
            if (v.startsWith("0b") && v.length() > 2) {
                String bits = v.substring(2);
                int width = c.bus(port).getSignals().size();
                if (bits.matches("[01]+") && bits.length() <= width) {
                    c.set(port, Long.parseUnsignedLong(bits, 2));
                } else {
                    c.set(port, bits);
                }
            } else if (v.startsWith("0x") && v.length() > 2) {
                c.set(port, Long.parseUnsignedLong(v.substring(2), 16));
            } else if (v.equals("z") || v.equals("x")) {
                c.set(port, v);
            } else {
                c.set(port, Long.parseUnsignedLong(v));
            }
        } catch (NumberFormatException e) {
            throw new App.UsageException("--inputs: not a value for " + port + ": " + value + "\n" + USAGE);
        } catch (IllegalArgumentException e) {
            throw new App.UsageException("--inputs: " + e.getMessage() + "\n" + USAGE);
        }
    }
}
