# logic-simulator
Simple app for simulating binary logic

## Building blocks

Gates (`AndGate`, `OrGate`, `XorGate`, `NandGate`, `NorGate`, `InverterLogicUnit`, wired
with `LogicSignal` or the `Gates` shorthand), `FlipFlop`/`Register` (optionally with a
write enable), `TriStateBuffer`, `BusSelector8By8Bit`, `HalfAdder`/`FullAdder`/
`RippleCarryAdder`, `Counter`, and Intel 8080 blocks: `RegisterFile`, `Alu` and `AluDatapath` (register file +
ALU + multiplexers + flags register executing MOV/MVI/ALU instructions one per clock). Every component
documents its input/output bus layout in its javadoc and rejects a wrongly-sized input
bus at construction (`UnexpectedBusWidthException`). Circuits can also be written as data, in a JSON netlist
format, and simulated by name: see [Netlists](#netlists); [Lessons](#lessons) build on them.

## Simulation semantics

The gate-level library (`com.darchan.physical`) is an event-driven simulator with
VHDL/Verilog-style **delta cycles**.

- **Simulator context.** Every signal and component is created with an explicit
  `com.darchan.physical.sim.Simulator`, which owns the event queue. There is no global state, so
  independent circuits (and tests) never interfere.
- **Scheduled writes.** Writing a signal (`SimpleSignal.setOn`, a gate re-evaluating, a
  flip-flop loading) never changes it immediately. The write is scheduled and becomes
  visible in the next delta cycle; if a signal is written several times in one delta the
  last write wins.
- **Delta cycles.** Each delta first commits all scheduled writes (update phase), then
  notifies the listeners of every signal that actually changed (evaluate phase). All
  listeners in a delta read the same values, and whatever they write lands in the next
  delta. A flip-flop therefore samples its *pre-edge* input: in a shift register every
  stage moves exactly one position per rising edge.
- **`settle()`.** `sim.settle()` runs delta cycles (and any delayed events) until nothing
  is scheduled. Testbench pattern: drive inputs, `settle()`, read outputs.
  `Clock.tick()` toggles the clock and settles, so after a tick every flip-flop has loaded
  and all combinational logic is stable.
- **Delays.** Gates have zero delay by default: one level of logic costs one delta cycle
  but no simulated time. `new LogicSignal(sim, bus, unit, delay)` adds a transport delay
  in simulated time units; `sim.runUntil(t)` runs up to time `t` (useful for circuits that
  never become quiescent, such as a ring oscillator with delays).
- **Feedback and oscillation.** Feedback is wired with a `Wire`: create it, build the logic
  that reads it, then `wire.connect(driver)`. Stable feedback (e.g. a cross-coupled NOR SR
  latch) settles normally. A zero-delay loop that never stabilises (an odd inverter ring,
  or releasing S and R of a NOR latch at the same instant) makes `settle()` throw
  `OscillationException` after `Simulator.DEFAULT_MAX_DELTA_CYCLES` (10,000) delta cycles,
  configurable with `new Simulator(maxDeltaCycles)`.
- **Clocking rule.** Keep logic off the clock path. A clock that passes through a gate
  arrives one delta later than the raw clock and races with flip-flops on the raw clock,
  exactly as in an HDL simulator. Use write-enables instead of gated clocks.
- **Four-valued signals, tri-state and shared buses.** Every signal has a `LogicValue`:
  `ZERO`, `ONE`, `Z` (high impedance: nothing drives it) or `X` (unknown, e.g. two drivers
  fighting). `getValue()` returns it; `isOn()` is `true` only for `ONE` (Z and X read as `false`), so code that
  only ever sees 0 and 1 can keep using it. A `Wire` may have any number of drivers and
  resolves them: no driver (or all drivers Z) → `Z`, one driver or agreeing drivers → that
  value, conflicting drivers → `X`. `TriStateBuffer` (data bus + enable) drives its data
  when enabled and `Z` otherwise; connect several to the same wires to share a bus
  (`Wire.createBus`, `Wire.connect(wires, drivers)`).
- **Gates are four-valued and pessimistic** (`ILogicUnit.evaluateValue`, also `LogicValue.and/or/xor/not`):
  - a `Z` on a gate input behaves like `X` (a floating CMOS input is not a level);
  - AND: any 0 → 0, all 1 → 1, otherwise X. OR: any 1 → 1, all 0 → 0, otherwise X. NAND/NOR invert those;
  - NOT and XOR: any Z or X input → X.

  So a controlling value (0 into AND, 1 into OR) masks an unknown input and anything else propagates: adders,
  the ALU and gate multiplexers inherit it, and `BusSelector8By8Bit` outputs X when a select bit that could
  decide the selection is unknown. `ILogicUnit.evaluate` remains the boolean view (`isOn()` of the result); a
  custom unit that only defines `evaluate` gets X whenever any input is unknown. An uninitialised feedback loop
  (a ring oscillator, a NOR latch) is X until something drives it to a known level, as in an HDL simulator:
  start a ring through a NAND enable, set or reset a latch.
- **Flip-flops** (`FlipFlop`, and therefore `Register`, `RegisterFile`, `Counter` and the flag flip-flops) follow
  the pessimistic rule of a Verilog edge-triggered UDP:

  | clock transition | Q becomes |
  |---|---|
  | 0 → 1 | D (X if D is Z or X) |
  | 0 → X/Z, X/Z → 1 (may be a rising edge) | Q if D equals Q, otherwise X |
  | 1 → 0, 1 → X/Z, X/Z → 0, X ↔ Z (cannot be a rising edge) | Q, unchanged |

  With a write enable, an unknown enable makes the gate multiplexer in front of D produce X, so the flip-flop
  latches X at the edge.
- **Storage elements and gate-level restore.** Every `FlipFlop`, `Register` and `Counter` is a `StateElement`
  (`physical.sim`): it registers itself with its `Simulator` at construction (a register or counter as one
  multi-bit element), so `sim.stateElements()` lists all the circuit's storage and nothing has to be listed by
  hand. `get(bit)` reads and `force(bit, value)` overwrites a stored level (visible after `settle()`). Names are
  hierarchical and stable: components name their storage from their own name (`RegisterFile` → `<name>.A` ...,
  `AluDatapath` → `<name>.regs.A` ... and `<name>.flag_CY` ... `flag_S`), and unnamed components get
  `sim.uniqueName(prefix)` (`ff0`, `reg1`, `counter0`, `regfile0`, `datapath0`) in construction order, so two
  identically built circuits have identical names. A last name segment `Z` or `X` is rejected (it would read as a
  snapshot mask).
- **Listeners** are notified on every change of the four-valued level (a change between
  0, Z and X reaches boolean-only listeners as `(false, false)`; override
  `ISignalChangeListener.valueChanged` to see the levels). They may add or remove listeners while being notified; each event is delivered
  to the listeners registered when delivery started.

## Behavioral 8080 and diagnostics

`com.darchan.behavioral.i8080.Cpu8080` is an instruction-level Intel 8080: all 256 opcodes (the undocumented
duplicates behave like their twins), data-sheet clock states (conditional `CALL` 17/11, conditional `RET`
11/5), `EI` taking effect after the following instruction, `DI`, `HLT`, and interrupts that inject a
single-byte instruction (normally `RST n`) at the next instruction boundary. Every flag comes from `Alu8080`,
the same golden model the gate-level `Alu` is tested against. Memory and I/O are the `MemoryBus` / `IoBus`
interfaces in `com.darchan.behavioral.bus` (`Ram` is 64 KiB of plain RAM). It passes the classic CP/M
diagnostics 8080PRE, TST8080, CPUTEST and 8080EXM with cycle counts identical to a reference emulator
(`./gradlew build` runs the first three; the ~24-billion-cycle 8080EXM is tagged `slow` and runs with
`./gradlew slowTest`). The diagnostics' binaries live in `src/test/resources/cpm/`; if one is missing, the tests
that need it are skipped locally but fail when the environment variable `CI` is `true` (GitHub Actions sets it),
so CI cannot pass by silently skipping them.

The CPU-agnostic diagnostics live in `com.darchan.diag` (implemented by the 8080 and, through probes and
`ClockedTarget`, by gate-level circuits; the SM83 will implement them too):

- `Snapshot` — ordered named `Field`s (name, width, value, display format) plus optional `MemoryRegion`s;
  `Snapshottable` (`snapshot()` / `restore()`); `SnapshotDiff` (field-by-field and byte-by-byte report);
  `SnapshotJson` (save/load, one field per line so files diff well); `RegisterDump`; `HexDump`.
- `diag.trace` — `TraceListener` gets one reusable `TraceEvent` per instruction (state *before* it executes);
  `TraceFormatter` writes the fixed line format below; sinks `TextTraceWriter` (file/stream), `InMemoryTrace`
  and `TraceRingBuffer` (last N instructions, formatted only when dumped). With no listener the CPU does no
  tracing work at all.
- `diag.run` — `DebugTarget` (step, counters, PC, snapshots, trace hook) and `Debugger`: step / step N /
  step N cycles / run / run-until, breakpoints on PC and cycle count, watchpoints on memory read/write/fetch and
  I/O ports, dumps on stop / every N cycles / on demand, and an `ExecutionFailure` carrying recent trace +
  registers + memory dumps if the model throws. Watchpoints come from bus decorators
  (`ObservedMemoryBus`/`ObservedIoBus`), so the CPU's fast path is untouched without a debugger. PC
  breakpoints (and PC checkpoints) fire only at real instruction boundaries: not right after `HLT` nor during
  the idle steps that follow, but again once execution resumes (e.g. when an interrupt handler returns).
  Budgets such as `run(Long.MAX_VALUE)` saturate (`Budgets.saturatedAdd`) instead of overflowing.
- `diag.compare` — lockstep comparison of two live models (`Lockstep`), of a live run against a recorded trace
  file (`GoldenTrace`) and against saved snapshot files at checkpoints (`SnapshotCheckpoints`); see below.
- `diag.repl` — `DebuggerRepl`, the interactive command-line debugger, over any `ReplTarget`.
- Ordinary log messages use `java.lang.System.Logger`.

### Trace format

One line per instruction, before it executes, designed for plain `diff`:

```
000000004924 000000000651 0100: 31 00 07  LXI SP,0700H   A=00 F=02 B=00 C=00 D=00 E=00 H=00 L=00 SP=0000 SZAPC=-----
```

cycles before the instruction (decimal, 12 digits) · instructions before it (decimal, 12 digits) · PC (hex) and
`:` · instruction bytes (padded to 8 columns) · two spaces · disassembly (`INT ` prefix if injected by an
interrupt; padded to 14) · registers `NAME=hex` · flags (`S Z AC P CY` as letters, `-` when clear). No trailing
spaces. Disassembly uses Intel mnemonics; undocumented opcodes are prefixed `*` (`*NOP`, `*JMP`, `*CALL`,
`*RET`). The full rules are in `TraceFormatter`'s javadoc.

Gate-level traces can have unknown bits. Each hex digit covers a nibble (the top digit only the register's
remaining bits) and prints `z` if every bit is Z, `x` if every bit is X, `?` if the nibble mixes Z, X and/or known
bits (`A=zF`, `A=x0`, `A=?3`); a Z or X flag prints `z` or `x` instead of its letter or `-` (`SZAPC=Sx--C`). These
are ordinary characters to golden-trace comparison, so a golden `0` against a live `x` is a mismatch.

### Examples

Run a CP/M `.COM` with a trace file (from the command line):

```
./gradlew installDist
build/install/logic-simulator/bin/logic-simulator run-com src/test/resources/cpm/TST8080.COM --trace tst.trace
```

The same in code, plus a breakpoint and a memory dump:

```java
CpmMachine m = CpmMachine.load(Path.of("TST8080.COM"));     // RAM + Cpu8080 + BDOS stub + Debugger
Debugger dbg = m.debugger();
try (TextTraceWriter trace = TextTraceWriter.toFile(Path.of("tst.trace"))) {
    dbg.addTraceListener(trace);
    dbg.addBreakpoint(0x0005);                               // stop before every BDOS call
    StopReason stop = m.run(1_000_000);                      // BREAKPOINT at 0005
    System.out.println(stop + "\n" + dbg.dump());            // registers
    System.out.println(dbg.hexDump(0x0100, 64));
    // 0100: C3 B2 01 4D 49 43 52 4F  43 4F 53 4D 20 41 53 53  |...MICROCOSM ASS|
    // ...
}
```

Any 8080 system, watchpoints and periodic dumps:

```java
Ram ram = new Ram();
Cpu8080 cpu = new Cpu8080(ram, myIoBus);
Debugger dbg = Debug8080.attach(cpu);                        // wraps the buses for watchpoints
dbg.addWatchpoint(Watchpoint.memoryWrite(0x2400, 0x3FFF));   // e.g. VRAM
dbg.addWatchpoint(Watchpoint.ioOut(0x03));
dbg.addDumpRange(0x2000, 0x100);
dbg.setDumpEvery(1_000_000);                                 // registers + range every 1M cycles (System.Logger)
StopReason stop = dbg.runUntil(() -> cpu.a() == 0x42, 50_000_000);
```

Snapshots, JSON and diffs:

```java
Snapshot before = cpu.snapshot().withRegion("ram", ram::peek, 0x0000, 0x10000);
SnapshotJson.save(before, Path.of("before.json"));
dbg.step(1000);
Snapshot after = cpu.snapshot().withRegion("ram", ram::peek, 0x0000, 0x10000);
System.out.println(SnapshotJson.load(Path.of("before.json")).diff(after).report());
// e.g.  4 field(s) and 2 memory byte(s) differ (expected vs actual)
//         PC          expected=0100  actual=01C4
//         ...
//         ram[2001]   expected=00  actual=3E
cpu.restore(before);                                         // registers, flags, counters
before.region("ram").ifPresent(ram::restore);                // and memory
```

### Lockstep comparison

Three ways to find the first point where a model goes wrong, all stopping at the first divergence with a
report that says where, what differs, and what the model(s) executed just before.

**Live against live** (`Lockstep`): step a trusted *reference* and a *candidate* side by side and compare
snapshots after every instruction, every N instructions, or at the first instruction boundary after every N
cycles (`Granularity`); a call never executes more than its `maxSteps` reference steps, in either
granularity. Fields can be ignored, reduced to a common set for different machines (`compareOnly`, which keeps
each field's `NAME.Z` / `NAME.X` masks so a floating gate-level bus does not compare equal to 00, and throws
`IllegalArgumentException` for a name neither snapshot has), and memory regions of both sides included.

```java
CpmMachine golden = CpmMachine.load(rom), candidate = CpmMachine.load(rom);
LockstepResult r = Lockstep.builder("reference", golden.debugger(), "candidate", candidate.debugger())
        .granularity(Granularity.everyStep())                 // or everySteps(n), everyCycles(n)
        .ignore("CYCLES")                                     // if timings legitimately differ
        .compareMemory("ram", golden.ram()::peek, candidate.ram()::peek, 0x0000, 0x0800)
        .build()
        .runUntil(golden::exited, 10_000_000);
if (r.diverged()) System.out.println(r.report());
```

A deliberately faulty candidate (its memory bus flips bit 0 of the byte read by instruction 437 of TST8080)
gives:

```
LOCKSTEP DIVERGENCE after step 438 (comparison #438, last match after step 437)
  reference "reference":   instruction 438, cycle 3139, PC=050B
  candidate "faulty":      instruction 438, cycle 3139, PC=050B
--- state diff (expected = reference, actual = candidate) ---
1 field(s) and 0 memory byte(s) differ (expected "reference after step 438" vs actual "faulty after step 438")
  A           expected=FF  actual=FE
--- reference "reference": last 16 instruction(s), '>' = executed last ---
  ...
  000000003122 000000000436 0507: AF        XRA A          A=FF F=56 B=12 C=FF D=12 E=FF H=12 L=FF SP=07BD SZAPC=-ZAP-
> 000000003126 000000000437 0508: 3A BF 06  LDA 06BFH      A=00 F=46 B=12 C=FF D=12 E=FF H=12 L=FF SP=07BD SZAPC=-Z-P-
--- candidate "faulty": last 16 instruction(s), '>' = executed last ---
  ...
```

**Narrowing a coarse divergence.** With `everySteps(n)` or `everyCycles(n)` a difference is first seen at the end of
a window. `Lockstep` then narrows it to the first diverging step and reports that, with the coarse comparison
kept below it (`Divergence.narrowing()`, `Divergence.firstStep()`):

1. **Restore**: if both sides can be rewound, both complete states are saved at every matching comparison; on a
   divergence they are restored and the window is re-run one step at a time. A side can be rewound if it was given
   a `StateSaver` (`Builder.restoreWith`) or its target's snapshot is complete
   (`Snapshottable.isSnapshotComplete()`, true for a gate-level `ClockedTarget`). A CPU's snapshot leaves its memory
   out, so give it a saver: `StateSaver.of(cpu).withMemory("ram", ram::peek, ram::restore, 0, 0x10000)`, or
   `CpmMachine.stateSaver()` (CPU, all RAM and the console length). The targets are left right after the
   diverging step; trace ring buffers are rolled back first, and other trace listeners do not see the re-run.
2. **Replay**: otherwise, or if the re-run does not reproduce the divergence, `Builder.replayWith(() -> setup())`
   builds a fresh, identically configured pair (checked: names, ignored fields, `compareOnly`, memory regions),
   replays the coarse comparisons up to the last match (which must match again) and then compares every step of
   the window. The original targets stay where the coarse comparison stopped them.
3. Otherwise the report says `NOT NARROWED: the first difference is somewhere in steps 401..450 (compared every 50
   step(s)): <reason>`.

**Determinism is required**: both mechanisms re-execute steps, so input stimulus (I/O, interrupts, a gate-level
testbench) must depend only on the saved or replayed state, not on wall-clock time or call order, and anything
outside the saved state sees the re-executed steps again. A re-run that finds no difference is reported as not
reproduced, never guessed, and a step that is found is cross-checked: both sides continue to where the coarse
comparison saw the divergence and must arrive in exactly the states it compared (or throw the same exception),
otherwise the re-run was not the run that diverged (an incomplete `StateSaver`, a non-deterministic side) and the
step is not reported. The window is re-run with both sides taking equal numbers of steps, so a difference
that is only one of timing (cycle granularity, different instruction timings) may not reproduce per step. An
exception inside a window is pinned to the step that threw, and a state difference before it is found first.

```java
LockstepResult r = Lockstep.builder("reference", golden.debugger(), "faulty", candidate.debugger())
        .granularity(Granularity.everySteps(50))
        .restoreWith(golden.stateSaver(), candidate.stateSaver())
        .build().runUntil(golden::exited, 10_000);
```

```
LOCKSTEP DIVERGENCE after step 438 (narrowed by restore from steps 401..450: compared every 50 step(s), seen at comparison #9 after step 450, last match after step 400)
  reference "reference":   instruction 438, cycle 3139, PC=050B
  candidate "faulty":      instruction 438, cycle 3139, PC=050B
--- state diff after step 438 (expected = reference, actual = candidate) ---
1 field(s) and 0 memory byte(s) differ (expected "reference after step 438" vs actual "faulty after step 438")
  A           expected=FF  actual=FE
--- coarse comparison #9 after step 450 (every 50 step(s)) ---
  reference "reference":   instruction 450, cycle 3266, PC=0528
  candidate "faulty":      instruction 450, cycle 3269, PC=06A6
9 field(s) and 0 memory byte(s) differ (expected "reference after step 450" vs actual "faulty after step 450")
  PC          expected=0528  actual=06A6
  ...
--- reference "reference": last 16 instruction(s), '>' = executed last ---
  ...
> 000000003126 000000000437 0508: 3A BF 06  LDA 06BFH      A=00 F=46 B=12 C=FF D=12 E=FF H=12 L=FF SP=07BD SZAPC=-Z-P-
```

**Against a golden trace file** (`GoldenTrace`). Record a trace once from a model you trust, keep the file (it is
plain trace text, so it diffs well in version control and could come from another emulator), and compare any
later run against it line by line:

```bash
# record (or GoldenTrace.record(debugger, path, maxCycles) in code)
build/install/logic-simulator/bin/logic-simulator run-com TST8080.COM --trace tst8080.trace
# compare later; exit code 1 and a report on the first mismatch (or if the run stops before the trace ends)
build/install/logic-simulator/bin/logic-simulator run-com TST8080.COM --golden tst8080.trace
build/install/logic-simulator/bin/logic-simulator run-com X.COM --golden other-emulator.trace --ignore-columns cycle
```

```java
GoldenTraceResult r = GoldenTrace.of(Path.of("tst8080.trace")).compare(machine.debugger(), 1_000_000);
```

`#` lines and blank lines in the file are skipped; `ignoreColumns` takes column names (`cycle`, `instruction`,
`pc`, `bytes`, `disassembly`, register names, `SZAPC`). The repository keeps a 650-line golden trace of TST8080
(`src/test/resources/golden/TST8080.trace`, recorded from this core after it passed all four CP/M diagnostics
with reference-exact cycle counts). A mismatch report:

```
GOLDEN TRACE MISMATCH at line 440 of TST8080.trace (instruction 438)
  expected: 000000003139 000000000438 050B: FE FF     CPI 0FFH       A=FF F=46 B=12 C=FF D=12 E=FF H=12 L=FF SP=07BD SZAPC=-Z-P-
  actual:   000000003139 000000000438 050B: FE FF     CPI 0FFH       A=FE F=46 B=12 C=FF D=12 E=FF H=12 L=FF SP=07BD SZAPC=-Z-P-
                                                                        ^
  differing columns: A: expected FF, actual FE
--- context: 8 matching line(s) before ---
  ...
  000000003126 000000000437 0508: 3A BF 06  LDA 06BFH      A=00 F=46 B=12 C=FF D=12 E=FF H=12 L=FF SP=07BD SZAPC=-Z-P-
--- the golden trace continues with ---
  000000003146 000000000439 050D: C4 A0 06  CNZ 06A0H      A=FF F=56 B=12 C=FF D=12 E=FF H=12 L=FF SP=07BD SZAPC=-ZAP-
  ...
```

A line shows the state *before* its instruction, so the culprit is the last context line (here `LDA 06BFH`).

If the live run stops (breakpoint, watchpoint, halt, the program's exit, the cycle limit) before the golden trace
ends, the state it stopped in is compared with the next golden line: `pc`, `cycle`, `instruction` and every
register column with a snapshot field of the same name (bytes, disassembly and flag groups cannot be rebuilt
from the state and are skipped, as are ignored columns). A difference is reported as a mismatch whose `actual`
line is rebuilt from the stopped state, so a fault that sends the program to its exit early is caught. Otherwise
the result is `matched()` but not `complete()` (`verified()` is both). `run-com --golden` exits 0 only when the
trace was verified, or when the only reason it was not reached to the end is `--max-cycles` (a deliberately
shortened check, which the output says); a mismatch or any other early stop exits 1, and bad arguments exit 2.

**Against saved snapshot files** (`SnapshotCheckpoints`): named checkpoints (after N instructions, at cycle N,
or the k-th time the PC reaches an address), one `SnapshotJson` file each. Record them once, verify later:

```java
SnapshotCheckpoints cps = SnapshotCheckpoints.in(Path.of("checkpoints"))
        .add(Checkpoint.atInstruction("i300", 300))
        .add(Checkpoint.atCycle("c3000", 3000))
        .add(Checkpoint.atPc("exit", 0x0000))
        .snapshot(() -> m.cpu().snapshot().withRegion("ram", m.ram()::peek, 0, 0x0800));
cps.record(m.debugger(), 1_000_000);                         // writes checkpoints/i300.json, ...
CheckpointReport r = cps.verify(other.debugger(), 1_000_000);  // later / another build
System.out.println(r.report());
// checkpoints: 1 of 3 passed; run ended: CONDITION (stopped at the first mismatch) at cycle 3009, PC=06AD
//   MATCH       i300 @ instruction 300  (instruction 300, cycle 2122, PC=0411)
//   MISMATCH    c3000 @ cycle 3000  (instruction 408, cycle 3009, PC=06AD): 11 field(s) and 11 memory byte(s) differ
//   NOT_REACHED exit @ PC=0000: not run: an earlier checkpoint mismatched
// --- c3000 @ cycle 3000 ---  (the SnapshotDiff and the last instructions follow)
```

### Gate level as a debug target, and co-simulation with the 8080

`com.darchan.physical.probe` exposes gate-level state to the diagnostics layer. A `ProbeSet` registers named
probes (dot-separated hierarchical names) on buses or signals of one `Simulator` and reads them as
`ProbeValue`s (`value()` reads Z/X as 0; `bits()` gives `0 1 z x` per bit). In snapshots every probe is a HEX
field; when bits are Z or X, extra fields `NAME.Z` / `NAME.X` hold their masks, so a floating or contended bus
shows up in a diff instead of silently reading as 0. `ClockedTarget` makes a clocked circuit a `DebugTarget`:
**one step is one clock cycle** (the stimulus drives the inputs, the circuit settles, the clock rises and falls),
so `Debugger`, `Lockstep`, `SnapshotCheckpoints` and traces work on it unchanged.

A `ClockedTarget` snapshot holds the probes, then `state.<name>` for every storage element of the simulator (with
`.Z`/`.X` masks), `tb.<name>` for testbench state registered with `addState` (e.g. a control unit's PC kept in
Java), `in.<name>` for inputs registered with `addInputs`, and `CYCLES`/`INSTRUCTIONS`. `restore(snapshot)` checks
that the snapshot fits the circuit (machine name, every storage element, no unknown `state.*` field) before
changing anything, forces all storage and inputs, sets the testbench state, settles the combinational logic, and
then re-reads every probe: if one differs, the circuit holds state the target does not know about (a latch built
from gates, an input neither registered nor re-driven each cycle), and restore throws `IllegalStateException`
rather than restoring silently lossily. A snapshot can also be restored into an identically built circuit.
`setCyclesPerStep` lets a datapath that executes one CPU instruction per clock be charged the CPU's cycle count.

```java
Simulator sim = new Simulator();
Clock clk = new Clock(sim, false);
Counter counter = new Counter(sim, clk, 4);
sim.settle();
ProbeSet probes = new ProbeSet(sim);
probes.add("count", counter.getOutputBus());
ClockedTarget target = new ClockedTarget("counter4", clk, probes);
target.setProgramCounter(() -> (int) probes.value("count"));  // optional: lets breakpoints use the count
Debugger dbg = new Debugger(target, null);
dbg.addBreakpoint(5);
dbg.run(1000);                                                 // BREAKPOINT after 5 clock cycles
```

`com.darchan.cosim` is the only production package allowed to use both layers (enforced by `ArchitectureTest`).
`AluDatapathCosim` runs one program of 8080 register instructions (MOV, MVI, ADD..CMP r, ADI..CPI) on the
gate-level `AluDatapath` (decoded by a small control unit, one instruction per clock) and on the behavioral
`Cpu8080`, and compares A F B C D E H L after every instruction:

```java
AluDatapathCosim cosim = new AluDatapathCosim(program);                  // or (program, stuckAt(3, false))
LockstepResult r = cosim.lockstep().run(cosim.instructionCount());
LockstepResult coarse = cosim.lockstep(Granularity.everyCycles(1000)).run(cosim.instructionCount());
```

`lockstep(granularity)` narrows a coarse divergence by restoring both layers (the CPU with all of RAM; the gate
level through its storage elements, its control unit's PC and control lines) and falls back to replaying a fresh
co-simulation. The gate level is charged the 8080's clock states per instruction, so cycle windows line up. A
properly driven datapath shows no Z or X anywhere (the control unit never leaves the operand selector floating).

A random 1500-instruction program agrees on both layers; with a stuck-at-0 fault on bit 3 of the ALU's operand
B the lockstep stops at the first instruction that needs that bit (`ADI 08H`: A expected 10, actual 08), and both
sides' traces look alike because the gate-level trace uses the control unit's PC and the 8080 disassembler.

### Waveforms (VCD) and simulator statistics

`VcdWriter` (`com.darchan.physical.wave`) records chosen probes to a Value Change Dump. Dotted probe names
become scopes (`alu.result` is `result` in scope `top.alu`), buses are vectors, Z/X bits are written as `z`/`x`
(including X propagated through gates and flip-flops).
VCD has one time axis but the simulator has simulated time *and* delta cycles, so the time mapping is a choice
(see the `VcdWriter` javadoc for the trade-offs):

| `Timing` | one VCD tick per | shows | use for |
|---|---|---|---|
| `SETTLE` (default) | `settle()`/`runUntil()` call, i.e. per `Clock.tick()` | settled values | zero-delay synchronous designs: clean cycle-level waves |
| `DELTA` | delta cycle | every intermediate value, glitches, carry ripple | debugging combinational logic and races (axis not physical) |
| `SIM_TIME` | simulated time unit | value at the end of each time step | circuits with transport delays driven by `runUntil` |

```java
try (VcdWriter vcd = VcdWriter.builder(probes).timing(VcdWriter.Timing.SETTLE).timescale("1ns")
        .topScope("counter4").open(Path.of("counter.vcd"))) {
    for (int i = 0; i < 40; i++) clk.tick();
}
System.out.println(sim.stats());   // or sim.toString()
// simulator: 40 run(s) (settle/runUntil), 0 time step(s)
//   delta cycles: ... total, per run min 1 / mean ... / max ...
//   events:       ... total, per run min 1 / mean ... / max ...
//   updates:      ... (... without a value change)
```

From the command line, `vcd-demo` writes a 4-bit counter (clock, count, next-state logic, individual bits):

```bash
build/install/logic-simulator/bin/logic-simulator vcd-demo counter.vcd --cycles 20 [--timing delta]
gtkwave counter.vcd        # GTKWave: drag signals from the SST tree into the wave pane
surfer counter.vcd         # Surfer (https://surfer-project.org), also runs in a browser: open the file there
```

`Simulator.stats()` (always on, cheap) counts runs, delta cycles and events (nets that changed) per
settle/runUntil — min/mean/max/total — plus updates that did not change a value and time steps;
`resetStats()` zeroes them.

### Interactive debugger

```
./gradlew installDist
build/install/logic-simulator/bin/logic-simulator debug src/test/resources/cpm/TST8080.COM
build/install/logic-simulator/bin/logic-simulator debug --raw prog.bin --org 0x200   # raw binary at 0200
```

Commands: `step [n]`, `next-cycles <n>`, `cont [max-cycles]`, `until cycle|instr <n>`, `break <addr>`,
`watch <r|w|rw|x> <addr[-addr]>`, `io <in|out|inout> <port>`, `breaks`, `delete <id|all>`, `regs`,
`mem <addr> [len]`, `dis [addr] [n]`, `history [n]`, `dump`, `trace on [file]` / `trace off`,
`save|load|diff <file.json>` (registers + all memory), `help`, `quit`. Addresses and ports are hex (`0100`,
`0x100`, `100H`), counts decimal. Every stop shows the reason, the next instruction and the registers. Ctrl-C
stops a running command; Ctrl-D or `quit` leaves. A command that fails (bad argument, malformed snapshot
file...) prints `error: ...` and the session goes on; a trace (`trace on`, to the console or a file) is switched off
and its file closed however the session ends. The REPL reads from any `Reader` and writes to any `PrintStream`, so sessions are scripted in tests
(`CpmReplTest`).

```
i8080 debugger. Type 'help' for commands.
-> 0100: C3 B2 01  JMP 01B2H
   PC=0100 SP=0000 A=00 F=02 B=00 C=00 D=00 E=00 H=00 L=00 INTE=0 HALT=0 EI_PENDING=0 CYCLES=0 INSTRUCTIONS=0
dbg> break 5
#2 break 0005 (BDOS call)
dbg> cont
[BREAKPOINT] breakpoint at 0005 (BDOS call) at cycle 86, instruction 8
-> 0005: D3 01     OUT 01H
   PC=0005 SP=07B7 A=00 F=02 B=00 C=09 D=01 E=03 H=00 L=00 INTE=0 HALT=0 EI_PENDING=0 CYCLES=86 INSTRUCTIONS=8
dbg> watch w 06BF
#3 watch [WRITE] 06BF
dbg> cont
MICROCOSM ASSOCIATES 8080/8085 CPU DIAGNOSTIC
 VERSION 1.0  (C) 1980
[WATCHPOINT] watch [WRITE] 06BF: WRITE 06BF value 44 at cycle 2235, instruction 318
-> 042F: 06 00     MVI B,00H
   PC=042F SP=07BD A=00 F=46 B=44 C=45 D=46 E=47 H=06 L=BF INTE=0 HALT=0 EI_PENDING=0 CYCLES=2235 INSTRUCTIONS=318
dbg> history 2
000000002221 000000000316 042C: 2E BF     MVI L,0BFH     A=00 F=46 B=44 C=45 D=46 E=47 H=06 L=4F SP=07BD SZAPC=-Z-P-
000000002228 000000000317 042E: 70        MOV M,B        A=00 F=46 B=44 C=45 D=46 E=47 H=06 L=BF SP=07BD SZAPC=-Z-P-
dbg> mem 06B0 32
06B0: 01 C3 00 00 21 7A 01 CD  4B 01 C3 00 00 BF 06 44  |....!z..K......D|
06C0: 00 00 00 00 00 00 00 00  00 00 00 00 00 00 00 00  |................|
dbg> save s.json
saved 15 field(s) and 65536 byte(s) of memory to s.json
dbg> cont
[WATCHPOINT] watch [WRITE] 06BF: WRITE 06BF value 45 at cycle 2278, instruction 324
-> 0439: 0E 00     MVI C,00H
   PC=0439 SP=07BD A=44 F=56 B=44 C=45 D=46 E=47 H=06 L=BF INTE=0 HALT=0 EI_PENDING=0 CYCLES=2278 INSTRUCTIONS=324
dbg> diff s.json
5 field(s) and 1 memory byte(s) differ (expected "cycle 2235" vs actual "now")
  PC          expected=042F  actual=0439
  A           expected=00  actual=44
  F           expected=46  actual=56
  CYCLES      expected=2235  actual=2278
  INSTRUCTIONS expected=318  actual=324
  ram[06BF]   expected=44  actual=45
dbg> quit
```

## Netlists

A netlist is a circuit as data: a JSON document with a library of **modules** (ports, internal nets, instances of
primitives or other modules, and the connections between them). The format is language-neutral and fully specified
in [`docs/NETLIST_FORMAT.md`](docs/NETLIST_FORMAT.md) (normative, with examples) and
[`docs/schema/netlist.schema.json`](docs/schema/netlist.schema.json) (JSON Schema 2020-12), so a browser editor or a
lesson checker in another language can read and write it without this code.

```json
{"name": "half_adder",
 "ports": [{"name": "a", "dir": "in"}, {"name": "b", "dir": "in"},
           {"name": "sum", "dir": "out"}, {"name": "carry", "dir": "out"}],
 "instances": [{"name": "x1", "type": "XOR", "pins": {"in0": "a", "in1": "b", "out": "sum"}},
               {"name": "a1", "type": "AND", "pins": {"in0": "a", "in1": "b", "out": "carry"}}]}
```

- **Primitives:** `NOT`, `BUF`, `AND`, `OR`, `NAND`, `NOR`, `XOR`, `XNOR` (`inputs` 2..64, any `width`, bitwise),
  `TRISTATE` (`in`, `en` -> `out`), `DFF` (`d`, `clk`, optional `en` -> `q`, `init`), `CONST` (`value`).
- **Connections** map a pin to a signal: a net `a`, a bit `a[3]`, a slice `a[7:4]` (MSB first), a literal `0`, `1`,
  `0b0101`, or a concatenation `{a[3:0], b, 0}` (MSB first, as in Verilog). Bit 0 is the least significant bit.
- **Clocks** are not a primitive: a clock is a 1-bit top-level input wired straight to `DFF` clock pins. It starts
  low; other inputs start undriven (Z).
- `meta` objects (on the document, modules, ports, nets, instances) are free-form and kept on a round trip, e.g. for
  editor positions. The writer is deterministic: reading and writing a canonical file gives the same bytes.

**Code.** `com.darchan.netlist` is the model, reader and writer (pure data, no simulator underneath);
`com.darchan.netlist.validate` checks a design and explains every problem with a stable code (`NL013`), a location
(`adder8/fa3.cin`, `alu/carry[6:4]`) and a message a beginner can act on (the codes are listed in the spec, section
8); `com.darchan.netlist.elaborate` builds the circuit on the gate-level simulator:

```java
NetlistCircuit c = Elaborator.elaborate(NetlistReader.read(Path.of("adder.json")), "adder8");
c.set("a", 200); c.set("b", 100); c.set("cin", 0);
c.settle();
c.read("sum");            // ProbeValue: 2C (300 & 0xFF), with Z/X masks
c.read("fa3.ha2.sum");    // any net, by its path below the top
// c.tick() runs one clock cycle of a clocked design (settle, rising edge, falling edge)
ClockedTarget t = c.target("adder8");   // Debugger, Lockstep, snapshots, traces
```

**Names.** Every port and net of every instance has a path below the top module (`fa3.ha2.sum`); with the root (the
top module's name by default) in front it is the probe name (`adder8.fa3.ha2.sum`) in `c.probes()`, in snapshots and
in VCD files, where each segment is a scope. Every `DFF` is one storage element named after its instance path
(`counter4.r`), so `ClockedTarget` snapshots show it as `state.counter4.r` and restore it by name, and lockstep
narrowing works on netlists as on Java-built circuits. Top-level inputs appear as `in.<port>`.

**Library** (`src/main/resources/netlist/lib`): `arith.json` (half adder, full adder, 8-bit ripple-carry adder),
`storage.json` (8-bit register with write enable built from gates and a DFF, 4-bit counter) and `alu8080.json` (the
complete gate-level 8080 ALU). `LibraryEquivalenceTest` runs each next to the Java component it re-expresses
(`HalfAdder`, `FullAdder`, `RippleCarryAdder`, `Register`, `Counter`, `Alu`) and requires identical outputs including
Z and X: exhaustively (the adders with every 0/1/Z/X combination, the 8-bit adder and the ALU for all 2^17 and 2^20
0/1 inputs), plus random four-valued vectors, and in lockstep over thousands of clocks with Z/X stimulus and
snapshot/restore narrowing for the sequential parts.

**Command line:**

```bash
# exit 0 if there are no errors (warnings and notes are printed but fine), 1 if there are, 2 for a bad command line
./gradlew run --args="netlist validate src/main/resources/netlist/lib/alu8080.json"
./gradlew run --args="netlist validate mydesign.json --top full_adder --lib src/main/resources/netlist/lib/arith.json"

# simulate N clock cycles (or N input steps for a circuit without a clock) and write every net to a VCD file
./gradlew run --args="netlist vcd src/main/resources/netlist/lib/storage.json --top register8 --cycles 8 \
    --out reg.vcd --inputs we=1:0:0:1,d=0x5A:0x00:0b0000zzzz:0xFF"
```

`--inputs` gives each input a value (`12`, `0x0C`, `0b1100`, bits with `z`/`x`, or `z`/`x` for all bits), or one
value per cycle separated by `:` (the last repeats). `--clock` picks the clock when there are several, `--timing`
the VCD time axis (`settle`, `delta`, `sim-time`; see "Waveforms" above).

## Lessons

A lesson is one step of the guided path in [APP_VISION.md](docs/APP_VISION.md): a goal, the interface the learner's
circuit must have (module name, ports, an optional clock), the parts it may use, how it is checked, hints, and what it
unlocks. Lessons are plain JSON too, specified in [`docs/LESSON_FORMAT.md`](docs/LESSON_FORMAT.md) with a JSON Schema
in [`docs/schema/lesson.schema.json`](docs/schema/lesson.schema.json); the learner's answer is an ordinary netlist.

- **Allowed parts:** a list of primitive types and unlocked modules, each with an optional maximum, and a maximum in
  total; counted after flattening the learner's own modules, and reported per module.
- **Checks:** a truth table (rows, or every input combination with the expected outputs taken from a reference
  netlist); test vectors (set inputs, optionally tick the clock, expect outputs); or comparison with a reference
  netlist, exhaustive or with seeded random inputs (SplitMix64, specified so every implementation applies the same
  inputs), run side by side in `Lockstep`. Expected values use the netlist literal syntax with `X`, `Z` and `-`
  (don't care); an X or Z where 0 or 1 was expected is its own failure, "unknown value".
- **Hints** are keyed by failure kind, netlist diagnostic code (`NL030`) or output port, with `{port}`, `{expected}`,
  `{actual}`, `{inputs}`, `{step}` and `{cycle}` filled in; every kind has a built-in fallback.
- **Library:** a lesson can provide the modules earlier lessons unlock (by lesson id) or modules of its own, so the
  half adder you built becomes a part of the full adder lesson.

**Code.** `com.darchan.lesson` is the model, a strict reader, a canonical writer and an author-facing validator (pure
data on the netlist model); `com.darchan.lesson.check.LessonChecker` checks a solution in stages (read, validate,
interface, parts, elaborate, check), stops at the first stage with errors and returns a `CheckResult` with the first
failing step, the inputs, expected and actual value per output and a short waveform window; `CheckResultWriter`
writes it as JSON, `CheckReport` as text.

**Sample lessons** (`src/main/resources/lessons`): `ch1-not` (NOT from NAND only), `ch1-and-or` (AND and OR from NAND
and the unlocked NOT, at most 5 parts), `ch2-half-adder` (compared with the library half adder), `ch2-full-adder`
(from two unlocked half adders and an OR, 32 seeded random steps) and `ch3-register` (a 1-bit register with enable
from a provided flip-flop, test vectors with clock ticks). Each has a reference solution and deliberately wrong ones
in `src/test/resources/lessons/<id>/`.

```bash
# exit 0 if the solution passes, 1 if it fails, 2 for a bad command line, an unreadable file or a broken lesson
./gradlew run --args="check src/main/resources/lessons/ch1-not.json src/test/resources/lessons/ch1-not/wrong-unconnected.json"
./gradlew run --args="check src/main/resources/lessons/ch1-not.json mysolution.json --json"
```

```text
FAIL ch1-not at the check stage: 1 of 2 rows is wrong; the first is row 2.
error unknown_value y: At row 2 (a=1), output y is X but 0 was expected.
  hint: Output y is X when a=1. An X usually means a gate input is not connected: connect both inputs of your NAND gate to a.
  outputs: y = X, expected 0 (unknown)
  waveform:
    row         1  2
    a           0  1
    y           1  X
    y expected  1  0
warning netlist_note NL030 not_gate/n1.in1: input "in1" of NAND gate "n1" is not connected, so it reads as X (unknown). Connect it to a net, or to 0 or 1 if it should be constant.
  hint: A NAND input that is not connected reads as X (unknown). Connect it to a as well.
parts: 1 (NAND 1); per module: not_gate: NAND 1
```

## Testing

```bash
./gradlew test          # ~1,650 unit and property tests, ~40 s; report: build/reports/tests/test/index.html
./gradlew build         # compile + tests + JaCoCo report + coverage floors: what CI runs
./gradlew slowTest      # the tests tagged `slow`: 8080EXM, 23.8 billion emulated cycles, ~3.5 min
./gradlew pitest        # mutation testing, ~12 min; report: build/reports/pitest/index.html
```

**Kinds of tests.** JUnit 5 example tests per package (mirroring `src/main`), exhaustive tests where the domain is
small (every 8080 opcode taken/not taken, the ALU for all 8 operations x 256 x 256 x carry, the netlist library
parts against the Java components they re-express), the CP/M diagnostics
(8080PRE, TST8080, CPUTEST in `build`; 8080EXM in `slowTest`), golden traces, fault-injection tests for the
comparison tools, scripted REPL sessions, and `ArchitectureTest` (layering, ArchUnit).

**Property-based tests** (jqwik 1.10.2, `*PropertyTest`, run by the JUnit Platform next to Jupiter) state laws and
check them on random inputs, 1,000 tries each unless a test says otherwise (about 8 s in all):

- `Alu8080PropertyTest`: S/Z/P/fixed bits for every operation, ADD/ADC against a bit-serial adder, SUB/SBB as
  `A + ~B + !borrow`, the ADD/SUB inverse relations with carry, CMP == SUB flags, AND/OR/XOR identities, INR/DCR wrap,
  DAA == decimal addition, rotates, DAD.
- `Cpu8080PropertyTest`: PUSH/POP for every register pair (stack pointer anywhere, including wraparound), CALL/RET,
  RST, XCHG/XTHL involutions, DAD, INX/DCX and PC wraparound at 0xFFFF, ALU instructions against `Alu8080` (CMP keeps
  A), random state -> snapshot -> JSON -> restore.
- Gate level: `GateLevelAluPropertyTest` (gate ALU and ripple-carry adder against `Alu8080` with random Z/X inputs:
  a known output bit must be right for *every* way the unknown inputs could resolve, so an output that depends on an
  unknown input must be X), `FlipFlopPropertyTest` (four-valued clock/D/enable sequences against the table above),
  `RegisterPropertyTest`/`RegisterFilePropertyTest` (write-enable sequences against a model), and
  `ClockedTargetPropertyTest` (snapshot/restore on random stimulus including X).
- Diagnostics: `SnapshotPropertyTest` (JSON round trip for arbitrary snapshots: escapes, widths 1..64, regions;
  truncated, damaged and garbage files fail only with `IllegalArgumentException`; a snapshot never differs from
  itself), `TraceFormatPropertyTest` (arbitrary layouts and Z/X masks: lines keep their shape and `TraceLine` reads
  them back).

A failing property prints its seed and shrunk counter-example; jqwik keeps failed seeds in `build/jqwik-database` and
retries them first on the next run. Re-run one with `@Property(seed = "...")`.

### Mutation testing (PIT)

`./gradlew pitest` mutates `com.darchan.physical`, `behavioral`, `diag` and `cosim` (not `project.App`) and reports
which mutants (a flipped condition, a `+` turned into `-`, a deleted call, a changed return value ...) no test notices.
It is deliberately not part of `build`: a full run takes about 12 minutes on 4 threads. Reports: HTML in
`build/reports/pitest/index.html` (per class, with the surviving mutants marked on the source) and XML in
`build/reports/pitest/mutations.xml`. `.github/workflows/mutation.yml` runs it weekly and on demand and uploads the
HTML report; `python3 .github/scripts/pit-summary.py` prints the per-package table below from a report.

Configuration notes (`build.gradle`):

- PIT 1.22.1 and `pitest-junit5-plugin` 1.2.3 are pinned. 1.22.1 is the last PIT with the built-in history files;
  later versions moved incremental analysis to the commercial arcmutate plugin and refuse `withHistory`.
- Mutators: `DEFAULTS` (invert negatives, math, void-method calls, conditional boundary, increments, return values,
  "replace conditional by false"). `-PpitMutators=STRONGER` adds the switch mutator and "replace conditional by true"
  and is about 30% slower; it is a stricter measure but the same triage rules apply.
- Excluded tests: anything tagged `slow` (8080EXM) and `mutation-skip` (CPUTEST, 255 M cycles: about 2 s per run, and a
  mutant that loops would run it to its cycle budget). The fast CP/M diagnostics, the exhaustive ALU and opcode tests
  and everything else (none of the others takes more than about 2 s) stay in. Calls into `System.Logger` are not mutated.
- History: `.gradle/pitest-history.bin` lets a re-run skip mutants whose class and covering tests did not change, which
  makes a rerun after a small edit take a few minutes. Delete it for a from-scratch figure; the scheduled CI run
  always starts from scratch.

Results at this commit (`DEFAULTS`, from scratch, 3,059 mutants):

| package | line coverage | mutation score | before this work |
|---|---|---|---|
| physical | 98.9% | 98.0% | 83.2% |
| behavioral | 99.0% | 100.0% | 94.2% |
| diag | 98.0% | 96.7% | 73.8% |
| cosim | 100.0% | 98.0% | 93.9% |
| **all** | 98.5% | **97.7%** | **81.1%** (line 92.1%) |

(PIT's line coverage counts only the mutated classes.) With `STRONGER` (3,992 mutants) the score is 96.5% (3,854 killed). The
survivors left are equivalent mutants or not worth a test, for example:

- arithmetic on a `StringBuilder` initial capacity (`HexDump`, `SnapshotJson`); `return map` of an already empty map;
- a guard that another check makes redundant (`Cpu8080.requestRst` range before `requestInterrupt`'s, the
  `lastMatchingStep < 0` test in `Lockstep.narrow` next to `comparison() == 0`);
- code that is unreachable by construction (the reference-side branch of the narrowing cross-check: when the
  reference threw, the candidate has not moved yet, so there is nothing to cross-check);
- stale-listener cleanup whose only effect is skipping a redundant re-evaluation (`BusSelector8By8Bit`,
  `VcdWriter.close` behind its `closed` flag);
- boundary mutants in the malformed-line fallbacks of `TraceLine.parse` (every malformed line becomes one `line`
  column either way).

What this work found: `MemoryRegion` accepted a region whose last address overflows `int` (its `end()` went negative
and `SnapshotJson` wrote a file it then refused to load), and `DebuggerRepl` left its trace listener on the debugger
after `quit`/end of input (the next instruction run on that debugger then failed writing to the closed file); both are
fixed with regression tests.

### Coverage (JaCoCo)

`./gradlew test` writes `build/reports/jacoco/test/index.html` (and `jacocoTestReport.xml`); CI uploads it as the
`jacoco-report` artifact. `./gradlew check` (so `build`) fails when coverage falls below a floor, per top-level package
and overall (`jacocoVerifyPhysical` ... `jacocoVerifyLesson`, `jacocoTestCoverageVerification`). The floors sit a point or
two under what the tests reach so that a regression fails the build but one new untested line does not:

| scope | line floor (now) | branch floor (now) |
|---|---|---|
| `physical` | 97% (98.9%) | 97% (99.2%) |
| `behavioral` | 98% (99.5%) | 97% (99.3%) |
| `diag` | 97% (98.5%) | 95% (97.0%) |
| `cosim` | 98% (100%) | 98% (100%) |
| `netlist` (model, reader/writer, validator) | 98% (99.4%) | 96% (97.9%) |
| `netlist.elaborate` | 98% (100%) | 97% (99.2%) |
| `lesson` (model, reader/writer, validator, checker) | 97% (99.4%) | 95% (99.1%) |
| `project` (`App`, the CLI) | 60% (82.1%) | 60% (85.2%) |
| everything | 96% (98.4%) | 95% (97.6%) |

`project.App` is included, with a lower floor: its `main` and `System.exit` paths are only smoke-tested. Raise the
floors in `build.gradle` (`coverageFloors`) when the tests get stronger.
