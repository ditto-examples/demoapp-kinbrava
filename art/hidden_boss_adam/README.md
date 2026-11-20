# Approved Adam Fish asset entry point

Start with [the hidden-boss handoff](../../docs/hidden-boss-adam.md).

`hidden_boss_adam.json` selects the approved H3 art, office room and display
settings. It references the prepared source PNGs already checked into this repo.
The historical Adam folders retain iterations and generation provenance; they
are not the recommended integration inputs.

Export a self-contained package, without an API key or the original photographs:

```sh
python3 tools/art/export_hidden_boss_adam.py
```

Output: `build/art/hidden_boss_adam/`, with a portable manifest, both head-size
options, individual frames, sprite sheets, blinking idle states, all three
office rooms, the handoff document and SHA-256 checksums. Default: `detail`.

This is an approved art package. Runtime loading, combat rules, unlocking the
secret encounter and balance tuning are for the integration agent.
