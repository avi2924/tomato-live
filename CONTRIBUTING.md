# Contributing to Tomato Live

Thank you for your interest in contributing to Tomato Live.

This document describes the development workflow, coding conventions,
testing expectations, and contribution guidelines for the project.

## Getting Started

### Prerequisites

Ensure the following tools are installed.

- Java 21
- Git
- Docker Desktop
- Docker Compose
- Node.js LTS

### Clone the Repository

```bash
git clone https://github.com/avi2924/tomato-live.git
cd tomato-live
```

## Branching Strategy

The `main` branch represents the latest integrated version of the
application.

Development should take place on short-lived branches dedicated to
individual features, fixes, or documentation improvements.

### Branch Naming Conventions

| Prefix | Purpose | Example |
|---|---|---|
| `feature/` | New functionality | `feature/order-management` |
| `fix/` | Bug fixes | `fix/duplicate-assignment` |
| `chore/` | Infrastructure and configuration | `chore/docker-infrastructure` |
| `docs/` | Documentation | `docs/system-architecture` |
| `test/` | Automated testing | `test/dispatch-concurrency` |
| `refactor/` | Code restructuring | `refactor/order-service` |
| `perf/` | Performance improvements | `perf/geo-search` |
| `ci/` | Continuous integration | `ci/github-actions` |

### Creating a Branch

```bash
git switch main
git pull origin main
git switch -c feature/example-feature
```

## Commit Message Guidelines

This project follows the
[Conventional Commits](https://www.conventionalcommits.org/)
specification.

### Format

```text
<type>(optional-scope): <description>
```

### Commit Types

| Type | Description |
|---|---|
| `feat` | Introduces a new feature |
| `fix` | Resolves a bug |
| `docs` | Updates documentation |
| `style` | Applies formatting changes |
| `refactor` | Improves existing code structure |
| `test` | Adds or updates tests |
| `chore` | Updates tooling or configuration |
| `perf` | Improves performance |
| `ci` | Updates CI/CD configuration |
| `build` | Updates build configuration |

### Examples

```text
feat(auth): implement JWT authentication
feat(order): add idempotent order creation
feat(dispatch): implement nearest rider selection
fix(dispatch): prevent duplicate rider assignments
test(payment): verify webhook replay protection
docs: add system architecture diagram
chore: configure local Docker infrastructure
```

## Coding Standards

### Backend

- Use Java 21 language features where appropriate.
- Follow standard Java naming conventions.
- Organize packages by business functionality.
- Prefer constructor-based dependency injection.
- Keep controllers focused on HTTP request handling.
- Place business logic in service classes.
- Use DTOs for API requests and responses.
- Validate incoming requests.
- Handle exceptions consistently.
- Use Flyway migrations for database schema changes.
- Define transaction boundaries explicitly.
- Avoid exposing persistence entities directly through APIs.

### Frontend

- Use React with TypeScript.
- Prefer reusable functional components.
- Keep API communication separate from presentation logic.
- Provide loading, error and empty states.
- Maintain responsive and accessible interfaces.

### Database

- Define appropriate primary and foreign keys.
- Enforce business-critical invariants through database constraints.
- Add indexes based on query patterns.
- Avoid modifying previously applied migrations.
- Consider concurrent operations when designing transactions.

## Security Guidelines

- Never commit passwords, API keys, tokens or private credentials.
- Store environment-specific configuration in environment variables.
- Maintain an `.env.example` file with safe example values.
- Validate authentication and authorization for protected endpoints.
- Verify payment webhook signatures.
- Avoid logging sensitive customer information.
- Restrict evaluation endpoints to explicitly enabled environments.
- Validate resource ownership before returning order information.

## Testing Guidelines

Every feature should include tests appropriate to its behavior.

### Unit Tests

Test individual business rules and service methods.

### Integration Tests

Verify interactions between application components, databases,
message brokers and external interfaces.

### Concurrency Tests

Pay particular attention to the following scenarios.

- Multiple riders attempting to accept the same order.
- Concurrent assignments exceeding rider capacity.
- Duplicate order creation requests.
- Expired rider offers.
- Duplicate payment webhook events.
- Duplicate dispatch messages.
- Concurrent cancellation and assignment.

### Performance Tests

Evaluate the application under realistic workloads, including
frequent location updates and concurrent order dispatch.

## Pull Request Process

1. Create a dedicated branch.
2. Implement a focused change.
3. Add or update relevant tests.
4. Run applicable tests locally.
5. Update documentation where necessary.
6. Commit changes using Conventional Commits.
7. Push the branch to GitHub.
8. Open a pull request against `main`.
9. Review the changes and resolve any issues before merging.

## Pull Request Checklist

- [ ] The change has a clear purpose.
- [ ] The application builds successfully where applicable.
- [ ] Relevant tests pass.
- [ ] Error scenarios have been considered.
- [ ] Documentation has been updated where necessary.
- [ ] No secrets or credentials are included.
- [ ] Existing API contracts are preserved.
- [ ] Concurrency implications have been considered.
- [ ] Database migrations are included when required.

## Reporting Issues

When reporting a bug, include the following information.

- A clear description of the problem.
- Steps to reproduce the issue.
- Expected behavior.
- Actual behavior.
- Relevant logs with sensitive information removed.
- Operating system and application version.

## Architecture Principles

Contributions should preserve the following system guarantees.

- An order cannot have multiple active rider assignments.
- A rider cannot exceed the configured carrying capacity.
- Dispatch processing runs asynchronously.
- Order creation remains idempotent.
- Payment events are authenticated and processed idempotently.
- Unauthorized users cannot access another customer's order.
- AI-generated responses remain grounded in verified application data.

## Code of Conduct

Maintain respectful, constructive communication and provide
actionable feedback during reviews.