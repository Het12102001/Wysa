# Logical database schema

The approved logical design contains 11 application tables. The Milestone 1 brief establishes the count and defers the first business migration until the detailed schema has been finalized. The supplied brief does not name the approved tables. Add the authoritative table list, relationships and constraints here when the approved schema reference is available.

Milestone 1 configures Flyway and Hibernate validation without creating application tables. Flyway's schema history is infrastructure metadata outside the 11-table application design. Development and tests use the default PostgreSQL schema. Production uses a dedicated `mindreflect` namespace for both Hibernate and Flyway. The PostgreSQL provider and namespace choices do not change the logical table design.
