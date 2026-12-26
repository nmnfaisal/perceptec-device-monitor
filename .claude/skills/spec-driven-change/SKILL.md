---
name: spec-driven-change
description: Use when starting any new feature or change on the Device Monitor. Enforces spec-before-code — write or update the requirement, then the design note, then tasks, then implement — so every change traces back to the product spec. Use when the user says "propose a change", "spec this out", or begins work not yet covered by docs/.
---

# Spec-driven change workflow

This project is spec-first. The product spec (`docs/REQUIREMENTS.md` / "Product Requirements and Decisions") says WHAT; `docs/DESIGN.md` says HOW. No behavioural code lands without a line in one of them to trace back to.

## Steps

1. **Locate the requirement.** Find the product-spec item this change serves (a PR-/FR-/assumption id). If none exists, the change is either out of scope (stop and say so) or a genuine new requirement (add it to the product spec first, with a one-line reason).
2. **Write the design delta.** Add or amend the relevant section of `docs/DESIGN.md`: which package it touches, the value path, threading, state, error handling. Keep it defensible out loud.
3. **List tasks.** Break the change into small, ordered, testable steps. Name the tests first (parser, gap/dedup, storage are the core logic that must be tested).
4. **Implement only after 1–3 exist.** Keep the socket layer behind `DeviceGateway`; keep `domain` pure.
5. **Record decisions.** If you chose between real alternatives, add a short Context/Decision/Consequences record to DESIGN.md.

## Guardrails
- Respect the product spec's out-of-scope list (no charts, past-session browser, login, cloud sync, installer).
- Never add a requirement by implication — if behaviour isn't in the spec, surface it, don't silently build it.
- Treat medical/regulatory notes as design mindset, not compliance being implemented here.
