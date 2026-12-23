# Netlist format, version 1

*Status: normative. Machine-checkable companion: [`schema/netlist.schema.json`](schema/netlist.schema.json)
(JSON Schema 2020-12).*

A netlist describes a digital circuit as data: a library of **modules**, each with **ports**, internal **nets** and
**instances** of primitives or other modules, and the **connections** between instance pins and nets. It is plain
JSON so that any language can read and write it from this document alone; nothing in it depends on the Java
simulator in this repository, which is one implementation (reader/writer/validator in `com.darchan.netlist`, the
gate-level simulator behind it in `com.darchan.netlist.elaborate`).

The key words MUST, MUST NOT, SHOULD and MAY are used as in RFC 2119.

## Contents

1. [A first example](#1-a-first-example)
2. [Document](#2-document)
3. [Modules, ports and nets](#3-modules-ports-and-nets)
4. [Instances and connections](#4-instances-and-connections)
5. [Primitives](#5-primitives)
6. [Four-valued simulation semantics](#6-four-valued-simulation-semantics)
7. [Clocks and the top module](#7-clocks-and-the-top-module)
8. [Validation](#8-validation)
9. [Hierarchical names (probes, state, waveforms)](#9-hierarchical-names-probes-state-waveforms)
10. [Canonical layout](#10-canonical-layout)
11. [Versioning and extension](#11-versioning-and-extension)

## 1. A first example

A full adder built from two half adders and an OR gate. `half_adder` is itself a module of two primitives.

```json
{
  "format": "darchan-netlist",
  "version": 1,
  "top": "full_adder",
  "modules": [
    {
      "name": "half_adder",
      "ports": [
        {"name": "a", "dir": "in"},
        {"name": "b", "dir": "in"},
        {"name": "sum", "dir": "out"},
        {"name": "carry", "dir": "out"}
      ],
      "instances": [
        {"name": "x1", "type": "XOR", "pins": {"in0": "a", "in1": "b", "out": "sum"}},
        {"name": "a1", "type": "AND", "pins": {"in0": "a", "in1": "b", "out": "carry"}}
      ]
    },
    {
      "name": "full_adder",
      "meta": {"doc": "sum = a XOR b XOR cin; cout = majority(a, b, cin)"},
      "ports": [
        {"name": "a", "dir": "in"},
        {"name": "b", "dir": "in"},
        {"name": "cin", "dir": "in"},
        {"name": "sum", "dir": "out"},
        {"name": "cout", "dir": "out"}
      ],
      "nets": [
        {"name": "s1"},
        {"name": "c1"},
        {"name": "c2"}
      ],
      "instances": [
        {"name": "ha1", "type": "half_adder", "pins": {"a": "a", "b": "b", "sum": "s1", "carry": "c1"}, "meta": {"x": 40, "y": 10}},
        {"name": "ha2", "type": "half_adder", "pins": {"a": "s1", "b": "cin", "sum": "sum", "carry": "c2"}, "meta": {"x": 120, "y": 10}},
        {"name": "or1", "type": "OR", "pins": {"in0": "c1", "in1": "c2", "out": "cout"}}
      ]
    }
  ]
}
```

## 2. Document

A document is a JSON object (UTF-8, RFC 8259; a leading byte order mark MAY be present and MUST be ignored) with:

| member | required | value |
|---|---|---|
| `format` | yes | the string `"darchan-netlist"` |
| `version` | yes | the integer `1` |
| `modules` | yes | array of [module](#3-modules-ports-and-nets) objects, in any order |
| `top` | no | name of the module to simulate when none is chosen otherwise |
| `meta` | no | object, free-form (see below) |

**Strictness.** Readers MUST reject a document with a member not listed in this specification (in any object other
than `meta`), with a duplicate key in any object, or with a value of the wrong JSON type. This catches typos such as
`"dirr"` instead of silently ignoring them.

**`meta`** may appear on the document, a module, a port, a net and an instance. It is an object whose contents are
not specified: layout positions, labels, colours, notes, lesson hints. Simulators MUST ignore it. Tools that read and
write documents MUST preserve every `meta` object they do not deliberately change: same members, same order, same
values (numbers keep their textual form, e.g. `2.50` stays `2.50`).

**Names** (modules, ports, nets, instances, pins, parameters) are identifiers: `[A-Za-z_][A-Za-z0-9_]*`. They are
case-sensitive. Within one module, ports, nets and instances share one namespace (an instance and a net cannot both
be called `sum`) because they become segments of one hierarchical name (section 9). The upper-case names `X` and `Z`
are reserved (they denote the unknown and floating levels, and the snapshot fields that hold them) and MUST NOT name a
port, net or instance. A module MUST NOT be named like a primitive.

**Combining documents.** A document is self-contained: every type it uses is a primitive or a module defined in it.
A host MAY combine documents (for example a learner's design plus a library of parts they have unlocked) by taking
the union of their modules; the same module name then MUST NOT have two different definitions. The Java API is
`Netlist.withLibrary`; the command line takes `--lib FILE`.

## 3. Modules, ports and nets

A module object has:

| member | required | value |
|---|---|---|
| `name` | yes | identifier, unique among the document's modules |
| `ports` | no | array of ports (default none) |
| `nets` | no | array of nets (default none) |
| `instances` | no | array of instances (default none) |
| `meta` | no | object |

A **port** is `{"name": ..., "dir": "in" | "out" | "inout", "width": N, "meta": {...}}`; a **net** is
`{"name": ..., "width": N, "meta": {...}}`. `width` is an integer from 1 to 64 and defaults to 1. A JSON number with a
zero fraction (`8.0`) is the integer it denotes, as in JSON Schema; writers SHOULD write plain integers.

Ports are nets of the module: connections inside the module may name ports and nets alike, and an `out` port may be
read inside the module (for example the carry chain of an adder). Directions are seen from inside the module:

- `in`: driven from outside. Nothing inside the module may drive it.
- `out`: driven inside the module, read outside.
- `inout`: may be driven from both sides; meant for shared tri-state buses.

Bit 0 of every port and net is the least significant bit.

## 4. Instances and connections

An instance object has:

| member | required | value |
|---|---|---|
| `name` | yes | identifier, unique in the module's namespace |
| `type` | yes | a [primitive](#5-primitives) name, or the name of a module of the document |
| `params` | no | object: parameter name to integer or string. Only primitives take parameters in version 1. |
| `pins` | no | object: pin name to connection string. A pin left out is unconnected. |
| `meta` | no | object |

The pins of a module instance are the ports of that module; the pins of a primitive are listed in section 5.

### Connection strings

A connection names what a pin is attached to, in a small expression language:

```text
signal  = part | "{" part { "," part } "}"
part    = name | name "[" index "]" | name "[" msb ":" lsb "]" | literal
literal = "0" | "1" | "0b" bin-digit { bin-digit | "_" }
index, msb, lsb = 1 to 7 decimal digits
```

Spaces (U+0020 only) MAY appear between tokens.

| connection | meaning | width |
|---|---|---|
| `a` | the whole net or port `a` | width of `a` |
| `a[3]` | bit 3 of `a` | 1 |
| `a[7:4]` | bits 7 down to 4 of `a`; `msb` MUST be ≥ `lsb` | msb − lsb + 1 |
| `0`, `1` | a constant bit | 1 |
| `0b0101` | a constant, most significant digit first; `_` separates digits | number of digits |
| `{c, a[3:0], 0b01}` | concatenation, most significant part first (as in Verilog): here bit 0 is `1`, bit 1 is `0`, bits 5..2 are `a[3:0]`, bit 6 is `c` | sum of the parts |

Concatenations do not nest. The width of a connection MUST equal the width of the pin. A constant may only be
connected to an input pin; to drive a net or an output port with a constant, use a `CONST` instance (section 5).
There is no implicit net declaration: every name used in a connection MUST be a port or net of the enclosing module.

Two pins connected to the same net bit are electrically the same wire. A net bit is **driven** by: the outside of the
module if it is an `in` or `inout` port bit, an output pin of an instance connected to it, and the outside again for
`inout` pins of submodules. Two ordinary drivers on one bit are an error (NL021, section 8); any number of
tri-state drivers (`TRISTATE` outputs, `inout` ports and pins, outputs of modules that drive them only through
tri-state buffers) may share a bit, and its level is their resolution (section 6).

## 5. Primitives

The primitive set is small and orthogonal: gates, a buffer, a tri-state buffer, a D flip-flop and a constant.
Everything else (adders, multiplexers, registers, counters, ALUs) is a module.

| type | parameters (default) | pins | behaviour |
|---|---|---|---|
| `NOT` | `width` (1) | `in`[W] → `out`[W] | bitwise inversion |
| `BUF` | `width` (1) | `in`[W] → `out`[W] | bitwise copy (a Z input gives X) |
| `AND` `OR` `NAND` `NOR` `XOR` `XNOR` | `inputs` (2), `width` (1) | `in0`[W] … `in{inputs−1}`[W] → `out`[W] | bit i of `out` is the gate applied to bit i of every input |
| `TRISTATE` | `width` (1) | `in`[W], `en`[1] → `out`[W] | `out` follows `in` while `en` is 1, is Z while `en` is 0 |
| `DFF` | `width` (1), `init` ("0") | `d`[W], `clk`[1], `en`[1] (optional) → `q`[W] | rising-edge D flip-flop with optional write enable |
| `CONST` | `value` (required) | → `out`[digits of `value`] | constant |

- `width` is an integer 1..64; `inputs` an integer 2..64. For `XOR` with more than two inputs `out` is 1 when an odd
  number of inputs are 1 (parity); `XNOR` is its inversion.
- `init` and `value` are strings in the literal syntax of section 4: `"1"`, `"0b1010"`. `init` gives the flip-flop's
  value before the first clock edge: either exactly `width` digits, or a single digit for all bits.
- `en` of a `DFF` is the only optional pin: unconnected means "load on every rising edge". Any other unconnected input
  pin reads as Z (and therefore acts as X inside gates).
- The DFF's enable is defined as the multiplexer `d' = (en AND d) OR (NOT en AND q)` in front of the flip-flop,
  evaluated with the gate rules of section 6, not as a gated clock.

Parameters not listed for a primitive are errors. Module instances take no parameters in version 1.

Example: two 4-bit values share a bus through tri-state buffers (`sel` chooses which one drives it), and a register
with a write enable loads the bus on rising edges of `clk` while `we` is 1.

```json
{
  "format": "darchan-netlist",
  "version": 1,
  "top": "bus_demo",
  "modules": [
    {
      "name": "bus_demo",
      "ports": [
        {"name": "clk", "dir": "in"},
        {"name": "we", "dir": "in"},
        {"name": "sel", "dir": "in"},
        {"name": "a", "dir": "in", "width": 4},
        {"name": "b", "dir": "in", "width": 4},
        {"name": "q", "dir": "out", "width": 4}
      ],
      "nets": [
        {"name": "bus", "width": 4},
        {"name": "nsel"}
      ],
      "instances": [
        {"name": "inv", "type": "NOT", "pins": {"in": "sel", "out": "nsel"}},
        {"name": "drive_a", "type": "TRISTATE", "params": {"width": 4}, "pins": {"in": "a", "en": "nsel", "out": "bus"}},
        {"name": "drive_b", "type": "TRISTATE", "params": {"width": 4}, "pins": {"in": "b", "en": "sel", "out": "bus"}},
        {"name": "r", "type": "DFF", "params": {"width": 4, "init": "0b0000"}, "pins": {"d": "bus", "clk": "clk", "en": "we", "q": "q"}}
      ]
    }
  ]
}
```

Example: slices, concatenation and constants. `y` is `x` with its nibbles swapped; `flags[3:2]` is the constant
`10`, `flags[1]` is `NOT x[7]` (a NOR with one input tied to 0) and `flags[0]` the parity of the low nibble.

```json
{
  "format": "darchan-netlist",
  "version": 1,
  "modules": [
    {
      "name": "swap_nibbles",
      "ports": [
        {"name": "x", "dir": "in", "width": 8},
        {"name": "y", "dir": "out", "width": 8},
        {"name": "flags", "dir": "out", "width": 4}
      ],
      "instances": [
        {"name": "b", "type": "BUF", "params": {"width": 8}, "pins": {"in": "{x[3:0], x[7:4]}", "out": "y"}},
        {"name": "k", "type": "CONST", "params": {"value": "0b10"}, "pins": {"out": "flags[3:2]"}},
        {"name": "n", "type": "NOR", "pins": {"in0": "x[7]", "in1": "0", "out": "flags[1]"}},
        {"name": "p", "type": "XOR", "params": {"inputs": 4}, "pins": {"in0": "x[0]", "in1": "x[1]", "in2": "x[2]", "in3": "x[3]", "out": "flags[0]"}}
      ]
    }
  ]
}
```

## 6. Four-valued simulation semantics

Every net bit has one of four levels: `0`, `1`, `Z` (high impedance: nothing drives it) and `X` (unknown: conflicting
drivers, or a value computed from unknown inputs). An engine MUST produce, for every net bit, the levels these rules
give once the circuit has settled. How it gets there (event-driven with delta cycles, levelised, compiled) is up to
the engine; the Java reference is event-driven with zero-delay delta cycles.

**Net resolution.** A net bit's level is the resolution of its drivers: no driver, or all drivers Z → `Z`; drivers
that are not Z all equal → that value; otherwise `X`. (Resolution is commutative and associative with Z as identity.)

**Gate inputs.** A `Z` arriving at a gate, buffer or flip-flop data input is treated as `X` (a floating CMOS input is
not a level).

**Gates** (pessimistic, as in Verilog):

| gate | result |
|---|---|
| AND | any input 0 → 0; all inputs 1 → 1; otherwise X |
| OR | any input 1 → 1; all inputs 0 → 0; otherwise X |
| NAND, NOR | inversion of AND, OR (X stays X) |
| XOR, XNOR | any input X or Z → X; otherwise parity (XNOR inverted) |
| NOT | 0 ↔ 1; X or Z → X |
| BUF | 0 → 0, 1 → 1; X or Z → X |

So a controlling value (0 into AND/NAND, 1 into OR/NOR) masks an unknown input; nothing masks an unknown XOR input.

**Tri-state buffer**, per bit:

| `en` | `in` 0/1 | `in` X/Z |
|---|---|---|
| 1 | `in` | X |
| 0 | Z | Z |
| X/Z | X | X |

**D flip-flop**, per bit, on a change of `clk` (d is the value of the enable multiplexer, Z read as X):

| clock transition | q becomes |
|---|---|
| 0 → 1 | d |
| 0 → X/Z, X/Z → 1 (may be a rising edge) | q if d equals q, otherwise X |
| 1 → 0, 1 → X/Z, X/Z → 0, X ↔ Z (cannot be a rising edge) | q (unchanged) |

A flip-flop samples the value its `d` had *before* the edge: flip-flops on the same clock all load simultaneously,
so a shift register moves one place per edge. With an unknown `en` the multiplexer produces X and the flip-flop loads
X on a rising edge. Before the first edge `q` is `init`.

**Constants** drive their value forever.

**Combinational loops** (a path from a gate output back to its own input without a flip-flop) are allowed: this is
how latches are built. Their settled value is whatever the rules above reach; a loop that never settles (an odd ring
of inverters started from a known level) is an oscillation, which an engine SHOULD report. Starting from X a loop stays
X until something drives it to a known level (setting or resetting a latch).

## 7. Clocks and the top module

There is no clock primitive. A **clock** is a 1-bit `in` port of the top module that is connected, through any
number of module ports but through no gate, to the `clk` pin of at least one `DFF`. A test bench or simulator drives
it; it starts at 0. Gating a clock through logic is legal but makes flip-flops on the gated clock see their edge later
than flip-flops on the raw clock (a race in any delta-cycle simulator); validation reports it (NL041). Use a write
enable instead.

The **top module** is the circuit being simulated: `top` in the document, or chosen by the user (command line
`--top`). Its other `in` ports are test-bench inputs, which are Z until driven; its `out` ports are what is observed;
an `inout` port can be driven by the test bench (as one more tri-state driver) and observed.

## 8. Validation

*(to be specified with the validator)*

## 9. Hierarchical names (probes, state, waveforms)

*(to be specified with the elaborator)*

## 10. Canonical layout

Writers SHOULD produce this layout, which the Java writer does byte for byte; it keeps diffs small and makes the output
of different tools comparable:

- two-space indentation, `"key": value` with one space after the colon, a final newline;
- member order: document `format`, `version`, `top`, `meta`, `modules`; module `name`, `meta`, `ports`, `nets`,
  `instances`; port `name`, `dir`, `width`, `meta`; net `name`, `width`, `meta`; instance `name`, `type`, `params`,
  `pins`, `meta` (params and pins in their stored order);
- every port, net and instance on one line (`{"name": "a", "dir": "in"}`), `meta` objects on one line;
- defaults left out: `width` 1, empty `ports`/`nets`/`instances`, empty `meta`, no `top`;
- connections in canonical spelling: no spaces except `", "` between concatenation parts, single-bit literals as
  `0`/`1`, longer ones as `0b` and digits without `_`, `a[3:3]` as `a[3]`, a one-part concatenation without braces.

Reading then writing a document is lossless: the model it produces is identical, `meta` included.

## 11. Versioning and extension

`version` is incremented for any change a version-1 reader would misread or reject (a new member, primitive,
parameter or connection syntax). A reader MUST reject a document whose version it does not know. Tool-specific data
belongs in `meta`, which needs no version change.
