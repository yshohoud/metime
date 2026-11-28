## What and why

<!-- What changed and why. Link the spec and tasks, e.g. specs/001-app-core-settings/tasks.md T0xx. -->

## Tests

<!-- Which tests cover this change, and confirm they pass on both platforms. -->

## Constitution checklist

- [ ] Queries use parameters (no string-built SQL with user data)
- [ ] New backend endpoints are classified as authenticated or deliberately public (N/A until sync)
- [ ] No secrets in code, config, logs, docs or commit messages
- [ ] Untrusted input (shared content, files, fetched data) is validated before use
- [ ] Database changes are versioned, non-lossy and have a migration test and fixture
- [ ] Tests follow Principles V and IX (written first, deterministic, no network)
- [ ] No personal data in logs or diagnostics; nothing is sent off the device without opt-in
- [ ] Reviewed with the code-reviewer agent; medium-or-higher findings fixed
