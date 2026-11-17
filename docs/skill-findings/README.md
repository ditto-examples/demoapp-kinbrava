# Skill Findings

Errors, gaps and inconsistencies found in Ditto's agent skills (https://github.com/getditto/agent-skills) while building Rune Raid. Process: [../08-agent-skills-testing.md](../08-agent-skills-testing.md).

- **Log:** [FINDINGS.md](FINDINGS.md)
- **New finding:** copy [_TEMPLATE.md](_TEMPLATE.md) to `SF-###.md` (next free number), fill it in, add a row to the log.

## Skills version pins

| Date | agent-skills ref | Notes |
| --- | --- | --- |
| 2026-11-16 | `75f83fed81ae7124f8b0fd9843b67f036440cfda` (main, 2026-11-15) | Initial pin; SF-001–SF-005 found by reading against the Data Streams docs page |

## SDK versions under test

| Platform | Ditto SDK | Notes |
| --- | --- | --- |
| Swift (iOS, iPadOS, macOS) | 5.2.0 (`DittoSwiftPackage`, exact) | Data Streams via `@_spi(PreviewDataStreams)` |
| Kotlin (Android) | 5.2.0 (`com.ditto:ditto-kotlin`) | Data Streams via `@OptIn(PreviewDataStreams)`; AGP 9.5.1, KGP 2.4.21, Gradle 9.8.2, compileSdk 37 |
