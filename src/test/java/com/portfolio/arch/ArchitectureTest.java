package com.portfolio.arch;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFieldAccess;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.dependencies.SliceAssignment;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;

/**
 * ArchUnit architecture tests enforcing modular monolith layering.
 *
 * <p>Rules enforced:
 * <ul>
 *   <li>Controllers (api) depend only on services and domain, never on repositories or outbox directly</li>
 *   <li>Services depend only on repositories and domain, never on controllers</li>
 *   <li>Repositories depend only on domain, never on services or controllers</li>
 *   <li>Domain entities have no dependencies on any other layer</li>
 *   <li>No cyclic dependencies between packages</li>
 *   <li>No direct controller-to-repository calls</li>
 *   <li>Consumers (Kafka listeners) depend only on services and domain</li>
 * </ul>
 */
@AnalyzeClasses(packages = "com.portfolio")
class ArchitectureTest {

    // Package predicates
    private static final String BASE_PACKAGE = "com.portfolio";
    private static final String ORDER_API = BASE_PACKAGE + ".order.api..";
    private static final String ORDER_DOMAIN = BASE_PACKAGE + ".order.domain..";
    private static final String ORDER_OUTBOX = BASE_PACKAGE + ".order.outbox..";
    private static final String PAYMENT_API = BASE_PACKAGE + ".payment.api..";
    private static final String PAYMENT_DOMAIN = BASE_PACKAGE + ".payment.domain..";
    private static final String PAYMENT_SERVICE = BASE_PACKAGE + ".payment.service..";
    private static final String INVENTORY_DOMAIN = BASE_PACKAGE + ".inventory.domain..";
    private static final String INVENTORY_SERVICE = BASE_PACKAGE + ".inventory.service..";
    private static final String INVENTORY_CONSUMER = BASE_PACKAGE + ".inventory.consumer..";
    private static final String NOTIFICATION_DOMAIN = BASE_PACKAGE + ".notification.domain..";
    private static final String NOTIFICATION_SERVICE = BASE_PACKAGE + ".notification.service..";
    private static final String NOTIFICATION_CONSUMER = BASE_PACKAGE + ".notification.consumer..";
    private static final String OBSERVABILITY = BASE_PACKAGE + ".observability..";
    private static final String CONFIG = BASE_PACKAGE + ".config..";

    @ArchTest
    static final ArchRule controllers_depend_only_on_services_and_domain =
            classes()
                    .that().resideInAPackage("..api..")
                    .should()
                    .onlyDependOnClassesThat()
                    .resideInAnyPackage(
                            "..service..",
                            "..domain..",
                            "..observability..",
                            "java..",
                            "jakarta..",
                            "org.springframework..",
                            "io.micrometer..",
                            "com.fasterxml.jackson.."
                    )
                    .because("Controllers (API layer) should only depend on services and domain, never on repositories or infrastructure directly");

    @ArchTest
    static final ArchRule services_depend_only_on_repositories_and_domain =
            classes()
                    .that().resideInAPackage("..service..")
                    .should()
                    .onlyDependOnClassesThat()
                    .resideInAnyPackage(
                            "..repository..",
                            "..domain..",
                            "..api..",
                            "java..",
                            "jakarta..",
                            "org.springframework..",
                            "io.micrometer..",
                            "io.github.resilience4j..",
                            "com.fasterxml.jackson.."
                    )
                    .because("Services should only depend on repositories and domain, never on controllers or infrastructure");

    @ArchTest
    static final ArchRule repositories_depend_only_on_domain_and_spring_data =
            classes()
                    .that().resideInAPackage("..repository..")
                    .should()
                    .onlyDependOnClassesThat()
                    .resideInAnyPackage(
                            "..domain..",
                            "java..",
                            "jakarta..",
                            "org.springframework.."
                    )
                    .because("Repositories should only depend on domain entities and Spring Data, never on services or controllers");

    @ArchTest
    static final ArchRule domain_entities_have_no_layer_dependencies =
            classes()
                    .that().resideInAPackage("..domain..")
                    .should()
                    .onlyDependOnClassesThat()
                    .resideInAnyPackage(
                            "..domain..",
                            "java..",
                            "jakarta.."
                    )
                    .because("Domain entities must not depend on any application layer (services, controllers, repositories)");

    @ArchTest
    static final ArchRule consumers_depend_only_on_services_and_domain =
            classes()
                    .that().resideInAPackage("..consumer..")
                    .should()
                    .onlyDependOnClassesThat()
                    .resideInAnyPackage(
                            "..service..",
                            "..domain..",
                            "..consumer..",
                            "java..",
                            "jakarta..",
                            "org.springframework..",
                            "io.micrometer..",
                            "com.fasterxml.jackson.."
                    )
                    .because("Event consumers should only depend on services and domain, never on controllers or repositories directly");

    @ArchTest
    static final ArchRule no_direct_controller_to_repository_access =
            noClasses()
                    .that().resideInAPackage("..api..")
                    .should()
                    .accessClassesThat()
                    .resideInAPackage("..repository..")
                    .because("Controllers must not access repositories directly; they must go through services");

    @ArchTest
    static final ArchRule no_direct_controller_to_outbox_access =
            noClasses()
                    .that().resideInAPackage("..api..")
                    .should()
                    .accessClassesThat()
                    .resideInAPackage("..outbox..")
                    .because("Controllers must not access outbox infrastructure directly; outbox is an implementation detail of the domain layer");

    @ArchTest
    static final ArchRule no_direct_service_to_controller_access =
            noClasses()
                    .that().resideInAPackage("..service..")
                    .should()
                    .accessClassesThat()
                    .resideInAPackage("..api..")
                    .because("Services must not depend on controllers (no circular dependency)");

    @ArchTest
    static final ArchRule no_direct_repository_to_service_access =
            noClasses()
                    .that().resideInAPackage("..repository..")
                    .should()
                    .accessClassesThat()
                    .resideInAPackage("..service..")
                    .because("Repositories must not depend on services");

    @ArchTest
    static final ArchRule no_direct_consumer_to_repository_access =
            noClasses()
                    .that().resideInAPackage("..consumer..")
                    .should()
                    .accessClassesThat()
                    .resideInAPackage("..repository..")
                    .because("Consumers must not access repositories directly; they must go through services");

    @ArchTest
    static final ArchRule no_cyclic_dependencies_between_modules =
            slices()
                    .matching("com.portfolio.(*)..")
                    .should()
                    .beFreeOfCycles()
                    .because("There must be no cyclic dependencies between modules (order, payment, inventory, notification)");

    @ArchTest
    static final ArchRule layer_dependencies_flow_downward =
            SlicesRuleDefinition.slices()
                    .matching("com.portfolio.(order|payment|inventory|notification).(api|service|domain|repository|consumer|outbox)")
                    .should()
                    .respectDependencies(
                            "api",
                            "service",
                            "repository",
                            "domain",
                            "outbox",
                            "consumer"
                    )
                    .because("Dependencies must flow: api → service → repository → domain (downward only)");

    @ArchTest
    static final ArchRule observability_has_no_dependencies_on_application_layers =
            classes()
                    .that().resideInAPackage(OBSERVABILITY)
                    .should()
                    .onlyDependOnClassesThat()
                    .resideInAnyPackage(
                            "java..",
                            "jakarta..",
                            "org.springframework..",
                            "io.micrometer..",
                            "io.opentelemetry.."
                    )
                    .because("Observability configuration should not depend on application business logic");

    @ArchTest
    static final ArchRule config_has_no_dependencies_on_application_layers =
            classes()
                    .that().resideInAPackage(CONFIG)
                    .should()
                    .onlyDependOnClassesThat()
                    .resideInAnyPackage(
                            "java..",
                            "jakarta..",
                            "org.springframework..",
                            "org.apache.kafka.."
                    )
                    .because("Configuration classes should not depend on application business logic");
}