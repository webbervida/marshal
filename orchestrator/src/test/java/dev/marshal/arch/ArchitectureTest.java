package dev.marshal.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Package boundaries of the orchestrator itself (one Maven module; the boundaries live here). */
@AnalyzeClasses(packages = "dev.marshal", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule engineIsPure = noClasses()
            .that()
            .resideInAPackage("dev.marshal.engine..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "dev.marshal.store..",
                    "dev.marshal.run..",
                    "dev.marshal.sandbox..",
                    "dev.marshal.agents..",
                    "dev.marshal.gateway..",
                    "dev.marshal.approvals..",
                    "dev.marshal.cli..",
                    "java.sql..",
                    "java.net..",
                    "java.io..",
                    "java.nio.file..")
            .because("the scheduler is a pure function: no I/O, so replay and simulation are exact");

    @ArchTest
    static final ArchRule engineHasNoClockOrRandomness = noClasses()
            .that()
            .resideInAPackage("dev.marshal.engine..")
            .should()
            .callMethod(java.time.Instant.class, "now")
            .orShould()
            .callMethod(System.class, "currentTimeMillis")
            .orShould()
            .callMethod(System.class, "nanoTime")
            .orShould()
            .dependOnClassesThat()
            .haveFullyQualifiedName("java.util.Random")
            .because("time and randomness enter only through events");

    @ArchTest
    static final ArchRule graphIsLeaf = noClasses()
            .that()
            .resideInAPackage("dev.marshal.graph..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("dev.marshal.engine..", "dev.marshal.run..", "dev.marshal.store..");

    @ArchTest
    static final ArchRule storeKnowsNothingAboveIt = noClasses()
            .that()
            .resideInAPackage("dev.marshal.store..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "dev.marshal.engine..",
                    "dev.marshal.run..",
                    "dev.marshal.gateway..",
                    "dev.marshal.approvals..",
                    "dev.marshal.agents..");

    @ArchTest
    static final ArchRule gatewayDoesNotReachIntoTheEngine = noClasses()
            .that()
            .resideInAPackage("dev.marshal.gateway..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("dev.marshal.engine..", "dev.marshal.run..", "dev.marshal.approvals..");

    @ArchTest
    static final ArchRule onlyCommandsDependOnTheCli = noClasses()
            .that()
            .resideOutsideOfPackage("dev.marshal.cli..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("dev.marshal.cli..");

    @ArchTest
    static final ArchRule agentsCannotApprove = noClasses()
            .that()
            .resideInAnyPackage("dev.marshal.agents..", "dev.marshal.gateway..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("dev.marshal.approvals..")
            .because("agents can never approve (CHG-06)");
}
