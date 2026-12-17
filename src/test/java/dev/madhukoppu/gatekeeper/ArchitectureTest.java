package dev.madhukoppu.gatekeeper;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Hexagonal boundaries, enforced by the build rather than by good intentions. */
@AnalyzeClasses(packages = "dev.madhukoppu.gatekeeper", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule domainIsPureJava = noClasses().that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework..", "com.oracle..", "io.modelcontextprotocol..", "tools.jackson..",
                    "..application..", "..adapters..");

    @ArchTest
    static final ArchRule applicationDoesNotKnowAdapters = noClasses().that().resideInAPackage("..application..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..adapters..", "org.springframework.ai..", "com.oracle..", "io.modelcontextprotocol..");

    @ArchTest
    static final ArchRule adaptersDoNotTalkToEachOther = noClasses().that().resideInAPackage("..adapters.mcp..")
            .should().dependOnClassesThat().resideInAnyPackage("..adapters.oci..", "..adapters.terraform..",
                    "..adapters.persistence..", "..adapters.ai..", "..adapters.mock..");

    @ArchTest
    static final ArchRule webAdapterDoesNotBypassTheApplication = noClasses().that().resideInAPackage("..adapters.web..")
            .should().dependOnClassesThat().resideInAnyPackage("..application.port..", "..adapters.persistence..");
}
