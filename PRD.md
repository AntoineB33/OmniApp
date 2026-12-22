# Product Requirements Document (Core)

**Product:** OmniApp  
**Version:** 1.6.0  
**Phase:** Core Framework & Initial Module (Task Scheduler)

## 1. Executive Summary
**Aim:** to let the user do anything and know anything very rapidly, easily and intuitively. Every requirement below serves it.

*This document is agent-written. The owner's requirements are `docs/general/window_row.md` (the whole UI) and `docs/scheduler/` (the scheduler); where this document disagrees with them, they win.*

OmniApp is a unified, multi-platform workspace application. The initial release focuses on establishing the application framework, navigation scaffolding, and the first core module: a hierarchical Task Scheduler featuring advanced, spreadsheet-like interaction mechanics.

## 2. Platform Strategy
* **One Codebase:** Leverage Compose Multi-platform to write once and deploy everywhere.
* **Desktop-First Execution:** All interaction models (mouse events, keyboard modifiers, complex selections) must be perfectly executed on Windows Desktop before adapting the UX for Web, Android, and iOS.

## 3. Global UI/UX Requirements
* **Page Navigation:** The top left corner of the application must feature a persistent, accessible button triggering a drop-down menu. This menu serves as the primary routing mechanism to switch between different application pages (e.g., "Task Scheduler", and future modules).
* **Responsive Layout:** While optimized for desktop, the UI must gracefully scale to mobile viewports using Compose layout constraints.

## 4. Technical Constraints & Foundations
* **Database:** Must integrate a SQLDelight for local data persistence. Data must be saved locally and remain fully available offline.
* **Quality Assurance:** Behavior-Driven Development (BDD) / Test-Driven Development (TDD). No UI code is to be merged without corresponding ViewModel state tests passing.

## 5. Accounts, Persistence & Cross-Device Sync
* **The app works without an account, and never asks for one.** On its very first start — and again whenever the user logs out (or is logged out) — the device is on **This device only**: everything works, and the user's data stays on the device. The app says so, and that losing the device or uninstalling the app loses the data.
* **Nothing of the user's data is sent before they create an account.** A computer does not contact the server at all. A phone does for one thing, the "pause finished" cue the server pushes to it: for that it holds a **guest account**, with no email and no password, which carries when the phone is in use and when the next breaks are due, never the user's data.
* **Creating an account keeps the data.** A button lets the user create an account by giving an email (or a user name) and a password. What is on the device becomes that account's and is then sent, so that other devices can sign in to it. A phone's guest account becomes the new account, keeping its id.
* **Signing in switches accounts; nothing is deleted.** Signing in to an existing account connects the device to it and shows that account's data. The account the device leaves keeps everything — its data on the server and its own local copy on this device — and gets it back untouched if it signs in again. Device-level facts (this device's identity and its recorded screen time) are the device's, not the account's, and are unaffected by a switch. Signing in from a guest account that holds something first asks whether to add it to the account or leave it behind (2026-12-22).
* **The launch scripts skip this.** The per-account entry points in `scripts/` start the app already signed in to the account they name, so they are never on "This device only".
* **Offline-first:** the local database stays the source of truth and remains fully usable while the server is unreachable, from the first launch on.

## 6. Roadmap
* **v1.5.0 — delivered:** Priority assignment (absolute percentage, relative percentage, hours per day).
* **v1.6.0 — current release:** Automatically notifies the user when he/she needs to switch to which task to satisfy the task priorities. Cross-device cloud synchronization of the account's data, as specified in §5.
* **v2.0.0+:** Additional specialized pages accessible via the top-left navigation dropdown.
* **v3.0.0:** Real-time collaboration — several users working on shared data (multi-user; §5's accounts stay one person's data across their own devices until then).

*See `docs/PRD_TaskScheduler.md` for specific requirements regarding the Task Scheduler page.*