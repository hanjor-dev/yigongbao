# Online Restore Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make an authenticated local backup ZIP restore into COS and atomically rebind the online order's file records.

**Architecture:** The local service sends immutable ZIP manifest asset metadata during `prepare`. The online backup module persists an idempotent restore session and plan, signs COS PUT upload targets, validates submitted upload evidence, then updates or recreates `file_detail` records while retaining original file IDs and existing business relationships.

**Tech Stack:** Spring Boot, MyBatis-Plus, MySQL 8, x-file-storage COS/OSS presigned URLs, Vue 3/Element Plus.

**Spec:** Existing backup design and the restore-module audit from this conversation.

## Global Constraints

- Machine APIs remain HMAC authenticated.
- No COS delete is introduced by restore.
- A simulated backup ZIP is never restorable.
- A session is committed only when every planned asset has upload evidence.
- Existing file IDs and business relationships are retained whenever possible.

## Review Focus

- Deleted online orders must be skipped without uploading objects.
- A changed or duplicate upload manifest must not be committed.
- An unknown commit result must not trigger object deletion.
- Commit retry must remain idempotent.
- A batch task must continue after an individual order fails.

### Task 1: Restore protocol and persistent online session

**Files:** online restore controller/service/entities/mappers and unit tests.

- [ ] Write failing tests for prepare idempotency, deleted-order skip, and upload-target response.
- [ ] Persist `order_restore_session`, `order_restore_plan`, and planned asset metadata using existing migration tables.
- [ ] Make Prepare return the OpenAPI-compatible session ID, digest, status, and upload targets.
- [ ] Run backup-module tests.

### Task 2: COS upload targets and atomic commit

**Files:** online restore service, file-detail integration, tests.

- [ ] Write failing tests for complete-evidence validation and file-detail reconstruction.
- [ ] Generate short-lived PUT presigned URLs and persist target-object plans.
- [ ] Commit every planned upload atomically, updating/recreating `file_detail` records while retaining relationship IDs.
- [ ] Run backup-module tests.

### Task 3: Local protocol, task behavior, logs, and UI tracking

**Files:** local restore client/service/handler, restore tests, Vue composable.

- [ ] Write failing tests for manifest asset forwarding and skipped-order result.
- [ ] Forward immutable manifest assets, recognize skipped sessions, and persist job/snapshot evidence.
- [ ] Continue batch processing after per-order failures and log order/file/commit progress.
- [ ] Navigate to and poll the submitted restore task from the order page.
- [ ] Run local server and web tests/build.

### Task 4: Integration verification and review

- [ ] Run both backend test suites and the frontend production build.
- [ ] Review API request/response field compatibility and database migration coverage.
