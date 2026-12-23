# Ten simulated play styles

22 December 2026 · balance 8 and balance 13

All ten profiles played more distinct cards and spent less time waiting for power with the four returning classes. The biggest drop in waiting came from saving for expensive cards. Even the profile that always picked the cheapest card played about three more distinct cards in twelve casts.

| Group | Distinct cards seen | Distinct cards played | Extra wait | 1–2 power casts | 4+ power casts |
| --- | ---: | ---: | ---: | ---: | ---: |
| Original four, balance 8 | 5.92 | 4.03 | 10.55 s | 49.1% | 15.9% |
| Original four, balance 13 | 9.74 | 7.07 | 2.28 s | 88.2% | 3.0% |
| Four new classes, balance 13 | 9.94 | 7.24 | 1.71 s | 91.2% | 3.4% |

The two profiles that plan a follow-up landed at least one bonus hit in over 93% of sequences with returning classes and 100% with new classes. This measures opportunities in a controlled hand. It cannot tell us whether a person understood a combo, enjoyed the deck, recognized a digit or preferred one build.

## How the comparison works

We paired five strategies with two decision intervals. Each profile tried four classes in Raid, 1v1 and 2v2 with the same 128 seeds per class and mode. The three groups total 46,080 sequences and 552,960 casts. Each row averages 1,536 sequences of 12 casts, including the hand visible after the final draw.

- The simulator uses the game's fixed rotation for balance 8, weighted draw for balance 13, and each file's starting power, refill and cap. Extra wait counts only delays beyond the decision interval.
- Random, cheapest, immediate damage and follow-up profiles prefer affordable cards. The big-card profile saves for the most expensive visible card. Ties use seeded randomness. Damage profiles count printed direct damage and active bonuses. Planning also considers a second visible attack before a setup expires.
- One target stays alive and in range. Bonus hits count attacks that trigger the new setup or Hunt rules. Balance 8 had neither. Legacy effects such as poison and target weaknesses do not contribute to this metric.
- This isolates card choice. Support targets are assumed valid. The model omits power gifts, health costs, other combatants, time in flight, defenses and movement. See the separate [Raid](balance-sim.md) and [Arena](arena-sim.md) results for combat.

## Reproduce from the repository root

```sh
work=$(mktemp -d)
git show df466ed:balance/balance.json > "$work/v8.json"
c++ -std=c++17 -O2 tools/playtest/profiles.cpp -o "$work/profiles"
"$work/profiles" "$work/v8.json" balance/balance.json
```

## Results by profile

| Profile | Interval | Roster | Seen | Played | Wait (s) | Bonus hits | ≥1 bonus | 1–2 power | 4+ power |
| --- | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Random | 1200 ms | Original v8 | 5.92 | 5.47 | 12.96 | 0.00 | 0.00% | 49.53% | 14.93% |
| Random | 1200 ms | Original now | 10.15 | 8.23 | 3.02 | 1.12 | 77.41% | 86.76% | 2.69% |
| Random | 1200 ms | New classes | 10.38 | 8.37 | 2.35 | 2.41 | 97.46% | 89.94% | 2.82% |
| Random | 1800 ms | Original v8 | 5.92 | 5.40 | 5.27 | 0.00 | 0.00% | 55.33% | 10.70% |
| Random | 1800 ms | Original now | 10.20 | 8.55 | 0.04 | 0.97 | 72.07% | 83.58% | 2.97% |
| Random | 1800 ms | New classes | 10.48 | 8.81 | 0.00 | 2.24 | 95.51% | 86.98% | 3.99% |
| Cheapest | 1200 ms | Original v8 | 5.92 | 3.73 | 6.33 | 0.00 | 0.00% | 79.17% | 0.00% |
| Cheapest | 1200 ms | Original now | 9.73 | 6.97 | 0.69 | 1.47 | 83.59% | 100.00% | 0.00% |
| Cheapest | 1200 ms | New classes | 10.21 | 7.52 | 0.59 | 2.82 | 98.63% | 100.00% | 0.00% |
| Cheapest | 1800 ms | Original v8 | 5.92 | 3.73 | 1.57 | 0.00 | 0.00% | 79.17% | 0.00% |
| Cheapest | 1800 ms | Original now | 9.73 | 6.97 | 0.00 | 1.40 | 79.88% | 100.00% | 0.00% |
| Cheapest | 1800 ms | New classes | 10.21 | 7.52 | 0.00 | 2.71 | 98.63% | 100.00% | 0.00% |
| Save for big cards | 1200 ms | Original v8 | 5.92 | 3.92 | 24.22 | 0.00 | 0.00% | 5.56% | 34.72% |
| Save for big cards | 1200 ms | Original now | 10.40 | 7.50 | 10.71 | 0.53 | 42.25% | 69.78% | 8.23% |
| Save for big cards | 1200 ms | New classes | 10.49 | 7.55 | 8.91 | 1.54 | 79.88% | 79.13% | 8.82% |
| Save for big cards | 1800 ms | Original v8 | 5.92 | 3.92 | 17.62 | 0.00 | 0.00% | 5.56% | 34.72% |
| Save for big cards | 1800 ms | Original now | 10.40 | 7.50 | 4.20 | 0.55 | 43.95% | 69.78% | 8.23% |
| Save for big cards | 1800 ms | New classes | 10.49 | 7.55 | 2.40 | 1.70 | 83.20% | 79.13% | 8.82% |
| Immediate damage | 1200 ms | Original v8 | 5.92 | 3.33 | 13.17 | 0.00 | 0.00% | 51.39% | 18.06% |
| Immediate damage | 1200 ms | Original now | 9.33 | 6.46 | 2.09 | 1.63 | 89.97% | 93.19% | 1.87% |
| Immediate damage | 1200 ms | New classes | 9.35 | 6.39 | 1.45 | 4.14 | 99.80% | 94.27% | 2.72% |
| Immediate damage | 1800 ms | Original v8 | 5.92 | 3.72 | 5.60 | 0.00 | 0.00% | 57.17% | 13.66% |
| Immediate damage | 1800 ms | Original now | 9.04 | 6.03 | 0.00 | 1.60 | 87.89% | 92.52% | 1.92% |
| Immediate damage | 1800 ms | New classes | 9.19 | 6.14 | 0.00 | 4.13 | 100.00% | 94.22% | 2.21% |
| Plan a follow-up | 1200 ms | Original v8 | 5.92 | 3.33 | 13.17 | 0.00 | 0.00% | 51.39% | 18.06% |
| Plan a follow-up | 1200 ms | Original now | 9.33 | 6.48 | 2.04 | 1.96 | 93.68% | 93.41% | 1.88% |
| Plan a follow-up | 1200 ms | New classes | 9.36 | 6.40 | 1.43 | 4.43 | 100.00% | 94.29% | 2.57% |
| Plan a follow-up | 1800 ms | Original v8 | 5.92 | 3.72 | 5.60 | 0.00 | 0.00% | 57.17% | 13.66% |
| Plan a follow-up | 1800 ms | Original now | 9.05 | 6.05 | 0.00 | 2.00 | 93.29% | 92.61% | 1.89% |
| Plan a follow-up | 1800 ms | New classes | 9.20 | 6.18 | 0.01 | 4.44 | 100.00% | 94.24% | 2.23% |
