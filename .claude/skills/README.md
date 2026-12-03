# Agent skills

Vendored agent skills (SKILL.md format) for the Android app. The routing in `/AGENTS.md`
names them. Each skill folder keeps the upstream LICENSE.

| Skill | Upstream | Commit | License |
|---|---|---|---|
| android-kotlin-architecture | [haidrrrry/compose-kotlin-agent-skills](https://github.com/haidrrrry/compose-kotlin-agent-skills) `skills/` + needed `references/` (Hilt/Room/Coil refs dropped) | 3851303 | MIT |
| android-kotlin-compose | same as above | 3851303 | MIT |
| compose-expert | [aldefy/compose-skill](https://github.com/aldefy/compose-skill) `skills/compose-expert` (plugin-migration banner removed) | 6e838c0 | MIT |
| choosing-what-to-test, testing-coroutines-with-runtest, testing-flows-with-turbine, finding-nodes-by-tag-text-content, extracting-logs-with-logcat | [skydoves/android-testing-skills](https://github.com/skydoves/android-testing-skills) | 8665ed5 | Apache-2.0 |
| edge-to-edge, jetpack-compose-performance, testing-setup, anr-audit-and-fix, android-permissions-security, android-intent-security, android-profiler, android-cli | [android/skills](https://github.com/android/skills) (official, Google) | 7f7b217 | Apache-2.0 |

To update a skill, re-copy its folder from upstream and bump the commit here.
