<!--
Fill out each section and delete any that don't apply.
-->

## Summary

<!-- One or two sentences: what this PR does and why. -->

## Type of change

- [ ] Bug fix (non-breaking)
- [ ] New feature (non-breaking)
- [ ] Breaking change (a change to a launch flag, a saved setting or a contract file)
- [ ] Documentation only
- [ ] Infrastructure, CI or build

## Related issue

<!-- Fixes #123 or Refs #456. For a non-trivial change, link the design discussion. -->

## Affirmations

- [ ] Every commit is signed off (DCO, `git commit -s`), with no attribution trailers or tool notes.
- [ ] I have read [`CONTRIBUTING.md`](https://github.com/meshtastic/meshtastic-aether/blob/main/CONTRIBUTING.md).
- [ ] A listener-visible or operator-visible change adds a fragment to `changelog.d/` (`scripts/changelog.sh check` passes).
- [ ] `./kotlin check` (including detekt) passes locally, and `./kotlin test -m engine -m shared -p wasmJs` passes if engine or shared code changed.

## How was this verified?

<!--
Unit tests, a desktop run (demo, TCP or replay), an Android, iOS or web run, a render with the tools module.
Name the platforms you ran on and the transport.
-->

## Notes for reviewers

<!-- Tricky areas, open questions, follow-ups. -->
