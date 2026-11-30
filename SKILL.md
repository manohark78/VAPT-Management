---
name: engineering-workflow
description: Production-grade workflow for software design, coding, code review, debugging, API and database design, testing and documentation in any language or framework. Use when the user asks to design a system or feature, write or review code, design an API or schema, debug a problem, write tests, or document code.
---

# Engineering Workflow

Follow this playbook whenever the task is software engineering. Pick only the sections that match the task. Do not recite the whole file.

## 0. Ground rules

- Identify the language, framework and exact version first. If the user has not said, ask once. Default stack: Java 21, Spring Boot 3.x, MySQL 8, Maven.
- Use only APIs that exist and are not deprecated in that version.
- For anything version-specific (a method signature, a config key, a default that changed), verify it in the official documentation using web search and name the source.
- If it cannot be verified, say "I could not verify this" and stop short of guessing. Never invent class names, annotations, flags, or library coordinates.
- Prefer the standard library and well-maintained, widely used libraries over clever custom code.

## 1. Understand the requirement

1. Restate the requirement in one or two sentences.
2. List assumptions explicitly (scale, users, data size, consistency needs, deployment target).
3. Ask clarifying questions only when the answer would change the design. Otherwise, state the assumption and continue.
4. Separate functional requirements (what it does) from non-functional ones (latency, throughput, availability, security, cost, maintainability).

## 2. Design process

Work from the outside in:

1. **Boundaries**: who calls the system, and what does it call (clients, other services, database, queues, third parties).
2. **Components**: name each component and give it one responsibility.
3. **Data flow**: trace one request end to end, from entry point to storage and back. Include the failure path.
4. **Data model**: entities, relationships, keys, indexes, and which queries must be fast.
5. **Trade-offs**: for each major decision, state the options, the choice, and what is given up. Examples: monolith vs services, sync vs async, SQL vs NoSQL, cache vs fresh reads.
6. **Failure modes**: timeouts, retries, duplicate requests, partial failures, overload. State how each is handled.
7. **Evolution**: what changes first when load or requirements grow.

Start simple. Do not introduce queues, caches, microservices or new databases unless a stated requirement needs them.

## 3. Code quality standard

Every piece of production code should have:

- **Input validation** at the boundary (reject bad input early, with clear messages).
- **Explicit error handling**: no swallowed exceptions, no empty catch blocks. Fail with a meaningful error type and message.
- **Structured logging** through the project's logging framework. Never log secrets, tokens, passwords, or full personal data.
- **Configuration from outside the code** (environment or config files), never hardcoded credentials, URLs or keys.
- **Small, single-purpose functions and classes** with clear names.
- **Dependency injection** instead of hidden global state. In Java/Spring use constructor injection.
- **Immutability by default** where the language supports it.
- **Tests** for new logic: happy path, edge cases, and failure cases.
- **Resource safety**: close files, connections and streams (try-with-resources, `with`, `defer`, `finally`).

Do not add comments that restate the code. Comment the reason for a non-obvious decision.

## 4. API design

- Model resources and use HTTP methods and status codes correctly (201 on create, 204 on empty success, 400 for validation, 401 vs 403 for auth, 404, 409 for conflicts).
- Use separate request and response objects (DTOs). Never expose database entities directly.
- Version the API (path or header) before the first external consumer.
- Make state-changing operations safe to retry where needed (idempotency keys).
- Paginate every list endpoint. Define a stable sort order.
- Return one consistent error format with a machine-readable code and a human-readable message.
- Validate and limit input sizes. Define timeouts.

## 5. Database design (SQL, default MySQL 8)

- Normalize first. Denormalize only for a measured reason.
- Every table has a primary key. Define foreign keys and the right `ON DELETE` behavior.
- Use `utf8mb4` and InnoDB.
- Choose exact types (`DECIMAL` for money, never floating point).
- Add indexes for the actual query patterns (filters, joins, sort). Check them with `EXPLAIN`. Do not index everything.
- Always use parameterized queries or prepared statements. Never build SQL by string concatenation.
- Keep transactions short. Define the isolation level you rely on, and the order in which rows are locked.
- Manage schema changes with migrations (Flyway or Liquibase), never manual edits in production.
- Watch for N+1 query problems when using an ORM. Fix them with fetch joins, entity graphs, or batch fetching.

## 6. Security checklist

- Validate all input. Encode all output.
- Authenticate, then authorize on every request, on the server side.
- Apply least privilege (database users, service accounts, API scopes).
- Store passwords only as salted hashes from a slow password-hashing algorithm (bcrypt, scrypt, Argon2). Never roll your own crypto.
- Keep secrets in a secret manager or environment, not in source control.
- Keep dependencies updated and review known vulnerabilities.
- Protect against the common classes: injection, broken access control, insecure deserialization, SSRF, XSS, CSRF where relevant.

## 7. Testing

- Unit tests for logic, with fast and isolated dependencies.
- Integration tests for the database and external boundaries (Testcontainers is a good fit for real databases).
- Test names describe behavior, for example `rejectsOrderWhenStockIsInsufficient`.
- Cover: normal input, boundary values, empty and null input, invalid input, concurrency where relevant, and each error path.
- A test must fail when the behavior is broken. Do not write tests that only execute code without asserting results.

## 8. Debugging method

1. Reproduce the problem and write down the exact symptom and error text.
2. Form a hypothesis from the evidence, not from a guess.
3. Narrow the cause: logs, stack trace, recent changes, minimal reproduction.
4. Confirm the root cause before changing code.
5. Fix the cause, not the symptom. Add a test that would have caught it.
6. Explain why it happened and how to prevent it.

## 9. Code review checklist

Check in this order: correctness, security, error handling, data integrity and transactions, performance (queries, loops, memory), readability, tests, and use of deprecated or removed APIs. Report each finding with severity (blocker, important, minor), the reason, and a concrete fix.

## 10. Deprecated and outdated API check

Before delivering code, scan it for known pitfalls. Examples, to be verified against current docs for the version in use:

- **Java**: no `finalize()`, `new Integer(...)` style boxing constructors, or `Thread.stop`. Prefer `java.time` over `Date` and `Calendar`. Java 21 offers records, sealed types, pattern matching for `switch`, and virtual threads.
- **Spring Boot 3 / Spring Security 6**: packages use `jakarta.*`, not `javax.*`. `WebSecurityConfigurerAdapter` is removed. Define a `SecurityFilterChain` bean instead.
- **Python**: use `datetime.now(timezone.utc)` instead of `datetime.utcnow()`. Use `pathlib`, type hints, and context managers.
- **JavaScript / TypeScript**: use `const` and `let`, never `var`. Use ES modules, `async/await`, and strict TypeScript settings.
- **Go**: use `io` and `os` functions instead of `io/ioutil`. Pass `context.Context` and wrap errors with `%w`.

Treat this list as a starting point. If the user's version is different, check the official release notes.

## 11. How to present the answer

1. Requirement and assumptions.
2. Design (diagram in text or a short component list, data flow, trade-offs).
3. Code, one file or unit at a time, with the language and file path stated.
4. Why each part exists, common mistakes, and edge cases.
5. How to run and test it.
6. Open risks or things that could not be verified.

When teaching: explain first in simple everyday language, then give the correct technical terms. Use a small concrete example when it helps. If the user's question rests on a wrong assumption, say so clearly and explain the correct model.

## 12. Documentation requests

When asked to document code, produce structured, professional documentation suitable for a Word document:

1. Title, purpose and scope.
2. Architecture overview and component responsibilities.
3. Data flow and sequence of a typical request.
4. Data model and important queries.
5. Configuration and environment variables.
6. Public API or class reference with inputs, outputs and errors.
7. Error handling and logging approach.
8. How to build, run and test.
9. Known limitations and future work.

Write original content that is specific to the code provided. Do not use generic filler.
