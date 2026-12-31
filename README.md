# TicketFlow

## Démonstration du rendu

La branche `feature/suite-ticketflow` réunit le catalogue public, la réservation avec inventaire, le paiement simulé, les billets, l’annulation et les synthèses de gestion. Elle inclut les [notifications Kafka](docs/KAFKA-BOOKING.md), le [chat du catalogue via MCP](docs/ASSISTANT-PUBLIC.md) et la [recette locale de Telegram](docs/TELEGRAM.md). Les [commandes Windows](docs/DEMONSTRATION.md#démarrer-la-recette-complète-du-rendu), la [matrice de conformité](docs/CONFORMITE.md) et les [résultats de validation](docs/VALIDATION.md) décrivent l’environnement testé et les dépendances externes à qualifier.

**A hands-on reference project for learning Spring Cloud and microservices, built around a real-world ticket booking platform.**

TicketFlow is an open-source educational project that takes you from
"what is a microservice?" to building resilient, event-driven, observable
distributed systems with the Spring ecosystem.

Instead of yet another e-commerce demo, it tackles problems that naturally
require distributed-systems patterns: limited seat inventory, concurrent
bookings, unreliable payment providers, and asynchronous notifications.

## What you will learn

- **Service discovery & routing**: Eureka and Spring Cloud Gateway
- **Centralized configuration**: Spring Cloud Config with dynamic refresh
- **Inter-service communication**: declarative REST clients with OpenFeign
- **Resilience**: circuit breaker, retry, timeout, bulkhead and fallbacks (Resilience4J)
- **Event-driven architecture**: asynchronous messaging with Apache Kafka
- **Distributed transactions**: Saga pattern, Outbox pattern, idempotency
- **Containerization**: Docker and Docker Compose
- **Assistant**: natural-language catalogue search, private MCP tools and a read-only Telegram channel

## Architecture

| Module | Role | Key technology | Status |
|---|---|---|---|
| `customer-service` | Profile bound to the verified subject | Spring Web, JDBC and Keycloak | Local |
| `gateway` | Explicit routing, JWT validation and audit correlation | Spring Cloud Gateway | Local |
| `discovery-server` | Service registry | Eureka | Local |
| `event-service` | Catalogue, inventory and event summaries | Spring Web, JPA | Local |
| `config-server` | Centralized configuration | Spring Cloud Config | Local |
| `booking-service` | Booking lifecycle, seat allocation and confirmation outbox | OpenFeign, Resilience4j and Kafka | Local |
| `payment-service` | Simulated payments and refunds | Spring Web and Flyway | Demo |
| `ticket-service` | Ticket issuance and invalidation | Spring Web and Flyway | Local |
| `notification-service` | Confirmations, reminders and alerts | Kafka, JDBC and Flyway | Demo |
| `mcp-tool-server` | Private tools for the public catalogue | MCP Java SDK | Local |
| `assistant-service` | Catalogue chat and Telegram linking and queries | Chat Completions, MCP and Flyway | Demo |

```mermaid
flowchart LR
  Brave --> Gateway
  Brave --> Keycloak
  Telegram --> Gateway
  Gateway --> Event
  Gateway --> Customer
  Gateway --> Booking
  Gateway --> Payment
  Gateway --> Ticket
  Gateway --> Notification
  Gateway --> Assistant
  Booking --> Event
  Booking --> Ticket
  Booking --> Kafka
  Kafka --> Notification
  Notification --> Booking
  Notification --> Event
  Assistant --> MCP
  MCP --> Event
  Assistant --> Booking
```

The Windows launcher runs Java services with separate H2 databases under `.local-data`. Docker Compose runs Kafka and Keycloak with separate volumes. Config Server provides the local configuration and Eureka registers the business services.

## Roadmap

Each step has a Git tag and a lesson in `docs/lessons/`.

| Tag | Content |
|---|---|
| `step-00-setup` | Parent POM, repo structure, CI |
| `step-01-customer-service` | First business service |
| `step-02-gateway-static` | Gateway with static routes |
| `step-03-discovery` | Eureka + load-balanced routing |
| `step-04-event-service` | Second business service |
| `step-05-config` | Config Server |
| `step-06-booking-feign` | booking-service + OpenFeign |
| `step-07-resilience` | payment-service + Resilience4J |
| `step-08-kafka` | Events + notification-service |
| `step-09-saga` | Saga, Outbox, idempotency |
| `step-10-security` | Keycloak (customer-service integration) |
| `step-11-observability` | Tracing and metrics |
| `step-12-ai` | Spring AI |

To follow a lesson, check out its tag: `git checkout step-01-customer-service`.

## Tech stack

Java 21 · Spring Boot 4 · Spring Cloud 2025.1 · Resilience4j · Apache Kafka ·
Angular · Keycloak · H2 locally · Docker Compose · MCP

## Repository structure

    ticketflow/
    ├── docs/            # lessons, ADRs, templates
    ├── infra/           # docker-compose and infrastructure config
    ├── config-repo/     # configuration served by the config server
    └── services/        # one folder per microservice, each with its own README

Every module is independently runnable and testable, and documents itself in
its own `README.md`.

## Getting started

Prerequisites: JDK 21, Maven (or the included wrapper), Docker.

    git clone https://github.com/<your-user>/ticketflow.git
    cd ticketflow
    mvn clean verify

## Who is this for?

Java developers who know Spring Boot basics and want to move into
microservices, and anyone preparing for backend or architecture interviews.

<!--
## Contributing

Contributions, issues and exercises are welcome. A `CONTRIBUTING.md` will be
added soon.
-->

## License

To be defined (MIT recommended for an educational project).

## Author

**AHAIDOUS Khadija**   | [GitHub](https://github.com/kahaidous>) · [LinkedIn](https://www.linkedin.com/in/khadijaahaidous)
