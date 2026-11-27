# 0007. JPA annotations on domain classes

- Status: proposed
- Date: 2026-11-27

## Context
Services are layered `api` → `application` → `domain`, with `infrastructure`
holding adapters. The domain classes must be stored with JPA, and the layering
rules say the domain depends on no other layer.

## Decision
Domain classes carry the JPA annotations themselves. Repository ports live in
`application`; Spring Data interfaces in `infrastructure` implement them and
extend only the `Repository` marker, so that no unscoped finder exists.

## Alternatives considered
- Separate persistence entities and mappers in `infrastructure`: a domain free of
  persistence concerns, but every class and field written twice, with mapping
  code that must handle versions and lazy collections.
- XML mapping files: keeps the classes clean, but the mapping moves away from the
  code unnoticed and few developers read it.

## Consequences
- The domain depends on `jakarta.persistence` and needs a protected no-argument
  constructor; fields cannot be `final`.
- Behaviour such as lazy loading and flush order can reach domain code. Tests run
  against real PostgreSQL to catch it.
- If the model and the schema need to diverge (reporting, a second store),
  separating them becomes a refactoring.
