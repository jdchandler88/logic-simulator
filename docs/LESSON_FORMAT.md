# Lesson format, version 1

*Status: normative. Machine-checkable companion: [`schema/lesson.schema.json`](schema/lesson.schema.json)
(JSON Schema 2020-12), which refers to [`schema/netlist.schema.json`](schema/netlist.schema.json) for embedded
netlists.*

A lesson is one step of the guided path in [APP_VISION.md](APP_VISION.md): a goal, the interface the learner's
circuit must have, the parts it may use, how it is checked, and hints for when it is wrong. A lesson is a sandbox with
constraints, and the learner's answer is an ordinary netlist ([NETLIST_FORMAT.md](NETLIST_FORMAT.md)). Like netlists,
lessons are plain JSON that any language can read and write from this document alone. The Java implementation is
`com.darchan.lesson` (model, reader, writer, validator) and `com.darchan.lesson.check` (the checker); the command
line is `App check LESSON.json SOLUTION.json [--json]`.

The key words MUST, MUST NOT, SHOULD and MAY are used as in RFC 2119.

## Contents

1. [A first example](#1-a-first-example)
2. [Document](#2-document)
3. [Interface](#3-interface)
4. [Values](#4-values)
5. [Allowed parts](#5-allowed-parts)
6. [Library, references and unlocks](#6-library-references-and-unlocks)
7. [Checks](#7-checks)
8. [Hints](#8-hints)
9. [Checking a solution](#9-checking-a-solution)
10. [Layout convention](#10-layout-convention)
11. [Canonical layout](#11-canonical-layout)
12. [Versioning and extension](#12-versioning-and-extension)

## 1. A first example

The first lesson of chapter 1 (`src/main/resources/lessons/ch1-not.json`): build NOT from NAND gates. The learner
starts from an empty `not_gate` module; the check is a two-row truth table; the reference (a NOT primitive) implements
the `not_gate` part that solving the lesson unlocks for later lessons.

```json
{
  "format": "darchan-lesson",
  "version": 1,
  "id": "ch1-not",
  "title": "NOT from NAND",
  "chapter": 1,
  "goal": "Build a **NOT** gate from NAND gates only: the output `y` must be 1 when the input `a` is 0, and 0 when `a` is 1.\n\nA NAND gate outputs 0 only when *both* of its inputs are 1.",
  "interface": {
    "module": "not_gate",
    "ports": [
      {"name": "a", "dir": "in"},
      {"name": "y", "dir": "out"}
    ]
  },
  "parts": {
    "allow": [
      {"type": "NAND"}
    ]
  },
  "starter": {
    "format": "darchan-netlist",
    "version": 1,
    "top": "not_gate",
    "modules": [
      {
        "name": "not_gate",
        "ports": [
          {"name": "a", "dir": "in", "meta": {"layout": {"x": 0, "y": 40}}},
          {"name": "y", "dir": "out", "meta": {"layout": {"x": 160, "y": 40}}}
        ]
      }
    ]
  },
  "check": {
    "kind": "truth_table",
    "rows": [
      ["0", "1"],
      ["1", "0"]
    ],
    "reference": {
      "netlist": {
        "format": "darchan-netlist",
        "version": 1,
        "modules": [
          {
            "name": "not_gate",
            "ports": [
              {"name": "a", "dir": "in"},
              {"name": "y", "dir": "out"}
            ],
            "instances": [
              {"name": "inv", "type": "NOT", "pins": {"in": "a", "out": "y"}}
            ]
          }
        ]
      }
    }
  },
  "hints": [
    {"kind": "unknown_value", "text": "Output {port} is {actual} when {inputs}. An X usually means a gate input is not connected: connect both inputs of your NAND gate to a."},
    {"kind": "wrong_value", "text": "With {inputs} the output should be {expected}, but it is {actual}. What does a NAND gate output when both of its inputs carry the same value?"},
    {"kind": "disallowed_part", "text": "This lesson is about making NOT yourself, so only NAND gates are allowed."},
    {"code": "NL030", "text": "A NAND input that is not connected reads as X (unknown). Connect it to a as well."}
  ],
  "unlocks": ["not_gate"]
}
```

A solution is a netlist document with a module `not_gate`:

```text
{"format": "darchan-netlist", "version": 1, "modules": [
 {"name": "not_gate", "ports": [{"name": "a", "dir": "in"}, {"name": "y", "dir": "out"}],
  "instances": [{"name": "n1", "type": "NAND", "pins": {"in0": "a", "in1": "a", "out": "y"}}]}]}
```

## 2. Document

A document is a JSON object (UTF-8; a leading byte order mark MAY be present and MUST be ignored) with:

| member | required | value |
|---|---|---|
| `format` | yes | the string `"darchan-lesson"` |
| `version` | yes | the integer `1` |
| `id` | yes | lesson id (below) |
| `title` | yes | short title, a non-empty string |
| `chapter` | yes | chapter number, an integer from 1 |
| `meta` | no | object, free-form (as in netlists) |
| `goal` | yes | what to build, as short Markdown (CommonMark); a non-empty string |
| `interface` | yes | the required [interface](#3-interface) |
| `parts` | no | the [allowed parts](#5-allowed-parts); without it every primitive and every unlocked module may be used |
| `starter` | no | a netlist document (embedded, not a file name): the circuit the learner starts from |
| `library` | no | the [modules provided](#6-library-references-and-unlocks) to the learner |
| `check` | yes | how the circuit is [checked](#7-checks) |
| `hints` | no | array of [hints](#8-hints) |
| `unlocks` | no | array of module names that solving the lesson unlocks as parts (section 6) |

**Strictness** is as for netlists: readers MUST reject a member not listed in this specification (anywhere except
inside `meta` objects, including those of embedded netlists), a duplicate key, or a value of the wrong JSON type.

**Ids.** A lesson id is lower-case letters, digits, `-` and `_`, starting with a letter or digit
(`[a-z0-9][a-z0-9_-]*`), such as `ch2-half-adder`. It is stable: later lessons refer to it. A host that keeps
lessons as files SHOULD name each `ID.json`; netlist library ids follow the same syntax.

**Names** of modules and ports are netlist identifiers (`[A-Za-z_][A-Za-z0-9_]*`).

## 3. Interface

`interface` says what the learner's circuit must look like from outside:

| member | required | value |
|---|---|---|
| `module` | yes | the name the learner's top module must have |
| `ports` | yes | array of ports `{"name": ..., "dir": "in" \| "out", "width": N}` (`width` 1..64, default 1) |
| `clock` | no | the name of a 1-bit `in` port that is the lesson's clock |

The learner's module MUST have exactly these ports: the same names, directions and widths, and no others (their order
does not matter). `inout` ports are not used in lessons of this version.

**One clock per lesson.** A lesson has at most one clock, following the netlist clock convention
([NETLIST_FORMAT.md](NETLIST_FORMAT.md), section 7): it is a top-level input that the checker drives, starting low; a
clock cycle is a rising then a falling edge. The other `in` ports are the *inputs* the checks drive, the `out`
ports the *outputs* they compare. If the learner's circuit uses the clock port in a way that does not make it a
netlist clock (for instance a latch built from gates, where it passes through logic), the checker drives it as an
ordinary input: low at first, then high and low again for every clock cycle.

## 4. Values

Inputs to drive and expected outputs are written in the netlist literal syntax, per bit, extended with the four-valued
levels and a don't-care:

```text
value = digit | "0b" digit { digit | "_" }
digit = "0" | "1" | "X" | "x" | "Z" | "z" | "-"
```

The digits are most significant first; `_` only separates digits. `X` is the unknown level, `Z` the floating level
(nothing drives the net) and `-` means "don't care": that bit is not compared. A value for a port of width W has W
digits, or one digit, which stands for every bit (as a DFF's `init`): `"0"` is all zeros, `"-"` ignores the whole
port. A value has at most 64 digits (the schema cannot express that limit; readers check it). Writers use upper-case
`X` and `Z`.

Inputs MAY be `X` or `Z` (to test what a circuit does with an unknown input) but never `-`.

**Comparing an output.** Bit by bit, against the expected value:

- `-` matches anything;
- an expected `X` or `Z` MUST be matched exactly (an actual 0, 1 or the other level is a wrong value);
- where 0 or 1 was expected, an actual `X` or `Z` is an **unknown value**, a failure of its own kind: something is
  unconnected or driven by two outputs. Any other difference is a **wrong value**.

## 5. Allowed parts

`parts` restricts what the solution may be built from:

| member | required | value |
|---|---|---|
| `allow` | no | non-empty array of `{"type": T, "max": N}`: the part types allowed, each with an optional maximum count (`N` ≥ 0). Without `allow` every type is allowed. |
| `max_total` | no | the most parts in total, an integer ≥ 1 |

A type is a primitive (`NAND`, `DFF` ...) or a module the lesson [provides and unlocks](#6-library-references-and-unlocks).
"NAND only" is `{"allow": [{"type": "NAND"}]}`; "at most 5 gates" is `"max_total": 5` or a `max` on each type.

**Counting** happens after flattening the learner's own modules: an instance of a module the learner defined is
replaced by its contents, recursively, so helper modules cannot hide parts. Every primitive instance counts as one
part, and so does every instance of a provided module (it is not looked into). Constants written in connections
(`"in1": "1"`) are not parts; a `CONST` instance is. The checker reports the counts per type and, for every module
of the learner's that the top module uses, per module (flattened, for one instance of it).

The checker reports every instance of a type that is not allowed (`disallowed_part`, located at the
`module/instance` where it is placed), then, if all types are allowed, every limit that is exceeded
(`too_many_parts`).

## 6. Library, references and unlocks

**Provided modules.** `library` lists modules the learner may place as parts without building them:

| member | required | value |
|---|---|---|
| `lessons` | no | array of lesson ids: the modules those earlier lessons unlock are provided |
| `modules` | no | array of modules in the netlist module syntax, provided by this lesson itself |

A provided module is added to the learner's netlist before it is checked (as with `Netlist.withLibrary`), together
with the modules it uses. The learner's document MUST NOT define a module of the same name differently (it is an
`NL010` error in the validate stage); an identical copy is fine. Only the modules named in `lessons`' unlocks and in
`modules` may be placed; modules they merely use inside are not available as parts. The interface's module MUST
NOT be the name of a provided module.

**References.** Every check MAY name a `reference`: a trusted netlist implementing the interface. It generates
exhaustive truth tables, it is what a `reference` check compares against, and it implements what the lesson unlocks.
Lessons contain netlists, never code. A reference is either

- `{"netlist": {...}, "module": M}`: an embedded netlist document, or
- `{"library": ID, "module": M}`: a netlist library document by id. In this repository library `ID` is
  `src/main/resources/netlist/lib/ID.json` (`arith`, `storage`, `alu8080`); another host maps ids to its own
  documents.

`module` names the module implementing the interface and defaults to the interface's module name. The reference
MUST validate without errors with that module as top, and its ports MUST match the interface exactly.

**Unlocks.** `unlocks` names the modules that solving the lesson makes available: to later lessons through their
`library.lessons`, and in the sandbox. In this version a lesson can only unlock its own interface module, and then
its check MUST have a reference whose module has that name: the reference implements the unlocked part (with the
modules it uses). A host MAY substitute the learner's own solution instead, once it has passed.

**Catalog.** Lesson and library ids are resolved by the host. The Java `Catalog` resolves lesson `ID` to the file
`ID.json` next to the lesson being checked, then to the built-in `lessons/ID.json`, and library `ID` to the built-in
`netlist/lib/ID.json`.

## 7. Checks

`check` is an object whose `kind` is `truth_table`, `vectors` or `reference`. Every kind MAY have a
`reference` (section 6). Steps are numbered from 1.

### 7.1 Truth table

For combinational circuits: a lesson with a clock MUST NOT use it.

| member | required | value |
|---|---|---|
| `kind` | yes | `"truth_table"` |
| `inputs` | no | the input columns, in order; default: the interface's inputs in interface order |
| `outputs` | no | the output columns, in order; default: the interface's outputs |
| `rows` | yes | an array of rows, each an array of values (one per input column, then one per output column); or the string `"exhaustive"` |
| `reference` | with `"exhaustive"` | the reference netlist |

Every input of the interface MUST have a column. Each row is one step: drive every input, let the circuit settle,
compare every output column. With `"exhaustive"` the rows are every combination of the inputs (in the order of
section 7.4) and the expected outputs are whatever the reference produces, X and Z included; at most 16 input bits.

### 7.2 Vectors

For sequential (and combinational) circuits: a list of steps applied in order to one circuit, which keeps its state.

| member | required | value |
|---|---|---|
| `kind` | yes | `"vectors"` |
| `steps` | yes | non-empty array of steps `{"set": {...}, "tick": true, "expect": {...}}` |
| `reference` | no | the reference netlist |

A step drives the inputs in `set` (port → value; inputs not listed keep their values), lets the circuit settle, runs
one clock cycle if `tick` is true (default false; the lesson needs a clock), then compares the outputs in `expect`
(port → value; outputs not listed are not compared). The first step MUST set every input. The clock is never set.

### 7.3 Reference

Runs the reference and the learner's circuit side by side on the same inputs and compares every output after every
step, stopping at the first difference.

| member | required | value |
|---|---|---|
| `kind` | yes | `"reference"` |
| `stimulus` | yes | `"exhaustive"`, or `{"seed": S, "steps": N}` for N steps of seeded random inputs (S any 64-bit integer, N from 1 to 1 000 000) |
| `reference` | yes | the reference netlist |

Each step drives every input with the stimulus's next values, lets both circuits settle and, if the lesson has a
clock, runs one clock cycle; then every output of the learner's circuit MUST equal the reference's exactly (X and Z
included: the reference's values are the expected values). The Java checker runs both circuits in the diagnostics
layer's `Lockstep`, comparing the output probes after every step.

### 7.4 Stimulus

So that every implementation applies the same inputs:

- **Exhaustive**: let the inputs be `i₀ … iₙ₋₁` in interface order (or truth-table column order) and B the sum of
  their widths (at most 16). Step k, for k = 0 … 2^B − 1, applies the number k split into the inputs with `i₀` in
  the most significant bits and `iₙ₋₁` in the least significant: for inputs `a`, `b` the steps are `a=0 b=0`,
  `a=0 b=1`, `a=1 b=0`, `a=1 b=1`.
- **Random**: a SplitMix64 generator started at `seed`; for each step, for each input in interface order, the next
  64-bit number with all but the input's width low bits cleared. SplitMix64 (all arithmetic modulo 2^64, `>>>` a
  logical shift):

```text
next():
  state = state + 0x9E3779B97F4A7C15
  z = state
  z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9
  z = (z ^ (z >>> 27)) * 0x94D049BB133111EB
  return z ^ (z >>> 31)
```

  Started at seed 0, the first three numbers are `0xE220A8397B1DCDAF`, `0x6E789E6AA1B965F4` and
  `0x06C45D188009454F`.

## 8. Hints

`hints` is an array of objects:

| member | required | value |
|---|---|---|
| `kind` | no | a feedback kind (section 9.2), e.g. `"unknown_value"` |
| `code` | no | a netlist diagnostic code, e.g. `"NL030"` |
| `port` | no | a port of the interface |
| `text` | yes | the advice, a non-empty string, which MAY contain placeholders |

At least one of `kind`, `code` and `port` MUST be given. A hint *applies* to a feedback item when every key it gives
matches: the item's kind, the item's diagnostic code, and one of the ports the item is about (the failing outputs of
a value failure, the port of an interface mismatch). Of the hints that apply the one with the most keys wins, then the
first in the array. If none applies, the item gets the built-in hint of its kind (section 9.2).

**Placeholders** in `text` are replaced: `{port}` by the hint's port, or else the first port the item is about;
`{expected}` and `{actual}` by that output's expected and actual value; `{inputs}` by the inputs at that step
(`a=1, b=0`); `{step}` by the step number; `{cycle}` by the clock cycles completed by the end of that step for a lesson
with a clock, else by the step number. A placeholder with nothing to refer to becomes `?`. Any other `{name}` is a
lesson error.

## 9. Checking a solution

### 9.1 Stages

A checker runs these stages in order and stops at the first one that reports an error:

| stage | checks | failure kinds |
|---|---|---|
| `read` | the solution is a netlist document | `invalid_document` (with `NL001`…`NL003`) |
| `validate` | netlist validation of the solution with the provided modules added and the interface's module as top: no errors. Warnings and notes are carried to the result as `netlist_note` items, whatever stage the check stops at. Findings inside provided modules are left out. | `invalid_netlist` (with the code) |
| `interface` | the module exists and has exactly the interface's ports | `wrong_interface` |
| `parts` | only allowed types, no more than allowed (section 5) | `disallowed_part`, `too_many_parts` |
| `elaborate` | the circuit can be built and settles | `oscillation` |
| `check` | the truth table, vectors or reference comparison (section 7) | `wrong_value`, `unknown_value`, `oscillation` |

Before any of this the lesson itself is validated (columns are ports, values fit their ports, the reference exists,
validates and matches the interface, earlier lessons exist and unlock something, hint codes and placeholders are
known, the starter fits the interface ...). A lesson with problems is not used: that is an authoring error, not a
failed check. A lesson SHOULD also pass its own check with its reference in place of a solution (the parts rules
aside); the Java test suite checks this for every built-in lesson.

### 9.2 Feedback kinds

| kind | meaning | built-in hint |
|---|---|---|
| `invalid_document` | the solution file is not a netlist document | The file could not be read as a circuit. It must be a netlist document ("format": "darchan-netlist"); the message says where reading stopped. |
| `invalid_netlist` | netlist validation found an error | This mistake stops the circuit from being simulated. Fix it, then check again. |
| `netlist_note` | a netlist validation warning or note (severity `warning` or `info`); does not fail the check | This does not stop the check, but it often points at a mistake. |
| `wrong_interface` | the top module is missing, or its ports differ from the interface | The lesson needs a module with exactly the ports it lists: the same names, directions and widths. |
| `disallowed_part` | a part type the lesson does not allow, or a provided module that is not unlocked | Build it only from the parts this lesson allows. |
| `too_many_parts` | more parts of a type, or in total, than allowed | There is a smaller circuit: look for gates you can share or leave out. |
| `oscillation` | the circuit never settles (a loop of gates keeps changing) | Part of your circuit never settles: a loop of gates keeps changing (a ring with an odd number of inverting gates). Break the loop. |
| `wrong_value` | an output differs from the expected value (and is not X or Z where 0 or 1 was expected) | wrong value: compare what your circuit does with the expected outputs for these inputs. |
| `unknown_value` | an output is X or Z where 0 or 1 was expected | unknown value: something is unconnected or driven by two outputs |

### 9.3 Result

The result is a JSON document (Java: `CheckResult`, written by `CheckResultWriter`):

| member | value |
|---|---|
| `format`, `version` | `"darchan-check-result"`, `1` |
| `lesson` | the lesson id |
| `passed` | true if every stage passed |
| `stage` | the stage the check stopped at (`check` when it passed) |
| `message` | one sentence summing up the outcome |
| `steps` | once the check stage ran: `{"unit": "row" \| "step", "total": N, "run": N, "failed": N}` |
| `parts` | once the parts stage ran: `{"total": N, "types": {T: N, ...}, "modules": {M: {T: N, ...}, ...}}` (types in alphabetical order, modules top first) |
| `items` | feedback items: errors first, the first failing step first, then notes; at most a fixed number (Java default 20) |
| `omitted` | items left out because of that limit |

A feedback item has `kind`, `severity` (`error`, `warning` or `info`; only errors fail the check), `message` and
`hint`, and where they apply: `code` (netlist diagnostic code), `location` (a netlist location such as
`not_gate/n1.in1`, a JSON path in the solution, or the output port of a value failure), `step`, `cycle` (clock
cycles completed, for a lesson with a clock), `inputs` (port → value at that step), `outputs` (every compared output:
`{"port", "expected", "actual", "status": "ok" | "wrong" | "unknown"}`) and, for the first failing step only,
`wave`: the last few steps up to it (Java default 4), `{"steps": [...], "ticks": [...], "signals": [{"name", "dir",
"values", "expected"}]}` with every input and output (`ticks` only for a lesson with a clock, `expected` only for
outputs, `-` where nothing was expected). Values are written as in section 4.

A truth table and vectors run every step and report each failing one (up to the limit); a reference check stops at
the first difference. A seeded random stimulus gives the same result every time.

For the solution with `in1` of the NAND gate left unconnected, the example lesson's result is

```json result
{
  "format": "darchan-check-result",
  "version": 1,
  "lesson": "ch1-not",
  "passed": false,
  "stage": "check",
  "message": "1 of 2 rows is wrong; the first is row 2.",
  "steps": {"unit": "row", "total": 2, "run": 2, "failed": 1},
  "parts": {"total": 1, "types": {"NAND": 1}, "modules": {"not_gate": {"NAND": 1}}},
  "items": [
    {
      "kind": "unknown_value",
      "severity": "error",
      "message": "At row 2 (a=1), output y is X but 0 was expected.",
      "hint": "Output y is X when a=1. An X usually means a gate input is not connected: connect both inputs of your NAND gate to a.",
      "location": "y",
      "step": 2,
      "inputs": {"a": "1"},
      "outputs": [{"port": "y", "expected": "0", "actual": "X", "status": "unknown"}],
      "wave": {"steps": [1, 2], "signals": [{"name": "a", "dir": "in", "values": ["0", "1"]}, {"name": "y", "dir": "out", "values": ["1", "X"], "expected": ["1", "0"]}]}
    },
    {
      "kind": "netlist_note",
      "severity": "warning",
      "message": "input \"in1\" of NAND gate \"n1\" is not connected, so it reads as X (unknown). Connect it to a net, or to 0 or 1 if it should be constant.",
      "hint": "A NAND input that is not connected reads as X (unknown). Connect it to a as well.",
      "code": "NL030",
      "location": "not_gate/n1.in1"
    }
  ],
  "omitted": 0
}
```

and `App check` prints, without `--json`:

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

## 10. Layout convention

Netlist `meta` stays free-form; the checker ignores it. For editors and the future visualizer this convention is
RECOMMENDED, not enforced: an instance (or a port) MAY carry `"meta": {"layout": {"x": X, "y": Y, "rotation": R}}`,
with `x` and `y` the position of the part's centre in abstract grid units (y grows downwards) and `rotation` one of
`0`, `90`, `180`, `270` degrees clockwise (default 0). Tools that do not understand it keep it unchanged, as they
keep all `meta`.

```text
{"name": "n1", "type": "NAND", "pins": {"in0": "a", "in1": "a", "out": "y"}, "meta": {"layout": {"x": 80, "y": 40, "rotation": 0}}}
```

## 11. Canonical layout

Writers SHOULD produce this layout, which the Java writer does byte for byte, so that reading then writing a canonical
file gives back the same bytes:

- two-space indentation, `"key": value` with one space after the colon, a final newline;
- member order: document `format`, `version`, `id`, `title`, `chapter`, `meta`, `goal`, `interface`, `parts`,
  `starter`, `library`, `check`, `hints`, `unlocks`; interface `module`, `clock`, `ports`; parts `allow`,
  `max_total`; library `lessons`, `modules`; check `kind`, `inputs`, `outputs`, `rows`, `steps`, `stimulus`,
  `reference`; step `set`, `tick`, `expect`; reference `library`, `module`, `netlist`; hint `kind`, `code`,
  `port`, `text`;
- one line each for: every port, allowed part, row, step, hint, the `unlocks`, `lessons`, `inputs` and `outputs`
  arrays, a library reference and `meta`; objects and arrays holding those on several lines;
- embedded netlists and modules in the netlist canonical layout ([NETLIST_FORMAT.md](NETLIST_FORMAT.md), section 10),
  indented to their position;
- defaults left out: `width` 1, `tick` false, empty `set`/`expect`/`hints`/`unlocks`/`meta`, an empty library, no
  `parts`, `starter`, `clock` or `module`;
- values in canonical spelling: one digit as is, more as `0b` and the digits without `_`, `X` and `Z` upper case.

## 12. Versioning and extension

`version` is incremented for any change a version-1 reader would misread or reject (a new member, check kind, hint
key or value syntax). A reader MUST reject a document whose version it does not know. New feedback kinds MAY be added
to the result without a version change; consumers SHOULD treat an unknown kind like `wrong_value` and show its hint.
Tool-specific data belongs in `meta`.
