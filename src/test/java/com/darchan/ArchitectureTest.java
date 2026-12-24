package com.darchan;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * Layering rules for production classes only (tests may cross layers, e.g. the gate-level ALU test uses the
 * behavioral golden model). {@code com.darchan.cosim} is the one production package that may use both layers; no
 * layer may depend on it.
 *
 * <p>Netlists: the format model, reader/writer and validator ({@code com.darchan.netlist} and its subpackages except
 * {@code elaborate}) are pure data with no simulator underneath, so another language or tool could replace the
 * simulator; only {@code com.darchan.netlist.elaborate} builds circuits on the physical layer. The simulator layers
 * know nothing about netlists.
 *
 * <p>Lessons: {@code com.darchan.lesson} (the lesson model, reader/writer and validator) is pure data on top of the
 * netlist model; {@code com.darchan.lesson.check} (the checker) may also elaborate netlists and use the physical and
 * diagnostics layers. Nothing below depends on lessons.
 */
@AnalyzeClasses(packages = "com.darchan", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule physicalDoesNotDependOnBehavioral = noClasses()
            .that().resideInAPackage("com.darchan.physical..")
            .should().dependOnClassesThat().resideInAPackage("com.darchan.behavioral..");

    @ArchTest
    static final ArchRule behavioralDoesNotDependOnPhysical = noClasses()
            .that().resideInAPackage("com.darchan.behavioral..")
            .should().dependOnClassesThat().resideInAPackage("com.darchan.physical..");

    @ArchTest
    static final ArchRule diagDoesNotDependOnPhysical = noClasses()
            .that().resideInAPackage("com.darchan.diag..")
            .should().dependOnClassesThat().resideInAPackage("com.darchan.physical..");

    @ArchTest
    static final ArchRule diagDoesNotDependOnBehavioral = noClasses()
            .that().resideInAPackage("com.darchan.diag..")
            .should().dependOnClassesThat().resideInAPackage("com.darchan.behavioral..");

    @ArchTest
    static final ArchRule layersDoNotDependOnCosim = noClasses()
            .that().resideInAnyPackage("com.darchan.physical..", "com.darchan.behavioral..", "com.darchan.diag..")
            .should().dependOnClassesThat().resideInAPackage("com.darchan.cosim..");

    @ArchTest
    static final ArchRule layersDoNotDependOnNetlists = noClasses()
            .that().resideInAnyPackage("com.darchan.physical..", "com.darchan.behavioral..", "com.darchan.diag..")
            .should().dependOnClassesThat().resideInAPackage("com.darchan.netlist..");

    @ArchTest
    static final ArchRule netlistModelIsPureData = noClasses()
            .that().resideInAPackage("com.darchan.netlist..")
            .and().resideOutsideOfPackage("com.darchan.netlist.elaborate..")
            .should().dependOnClassesThat().resideInAnyPackage("com.darchan.physical..", "com.darchan.behavioral..",
                    "com.darchan.cosim..", "com.darchan.diag..", "com.darchan.netlist.elaborate..");

    @ArchTest
    static final ArchRule elaborationDoesNotUseBehavioralOrCosim = noClasses()
            .that().resideInAPackage("com.darchan.netlist.elaborate..")
            .should().dependOnClassesThat().resideInAnyPackage("com.darchan.behavioral..", "com.darchan.cosim..");

    @ArchTest
    static final ArchRule nothingBelowDependsOnLessons = noClasses()
            .that().resideInAnyPackage("com.darchan.physical..", "com.darchan.behavioral..", "com.darchan.diag..",
                    "com.darchan.cosim..", "com.darchan.netlist..")
            .should().dependOnClassesThat().resideInAPackage("com.darchan.lesson..");

    @ArchTest
    static final ArchRule lessonsDoNotUseBehavioralOrCosim = noClasses()
            .that().resideInAPackage("com.darchan.lesson..")
            .should().dependOnClassesThat().resideInAnyPackage("com.darchan.behavioral..", "com.darchan.cosim..");

    @ArchTest
    static final ArchRule lessonModelIsPureData = noClasses()
            .that().resideInAPackage("com.darchan.lesson..")
            .and().resideOutsideOfPackage("com.darchan.lesson.check..")
            .should().dependOnClassesThat().resideInAnyPackage("com.darchan.physical..", "com.darchan.diag..",
                    "com.darchan.netlist.elaborate..", "com.darchan.lesson.check..");
}
