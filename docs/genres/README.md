# Genres

A genre is a way Aether can sound. Each one is a complete piece on its own, and the packets heard on the air shape it as it plays. Pick one from the Genre button in the HUD, or start on one with `--genre <id>`. A change of genre fades over about eight seconds, never a cut, and the choice is kept for next time.

Every build lists every genre. Ambient is the default.

| Genre | Id | Tempo |
| --- | --- | --- |
| [Ambient](ambient.md) | `ambient` | free, no beat |
| [Dub](dub.md) | `dub` | 108 to 118 BPM |
| [Trance](trance.md) | `trance` | 132 to 140 BPM |
| [Melodic House](house.md) | `house` | 118 to 124 BPM |
| [Lo-Fi](lofi.md) | `lofi` | 76 to 86 BPM |
| [Holiday](holiday.md) | `holiday` | 84 to 104 BPM |
| [Fireplace](fireplace.md) | `fireplace` | none, no music |

Every genre but Fireplace, which has no music, plays in the day's key: the weekday picks the root and the time of day the mode, bright in the morning and darker at night. Each node keeps its own voice, so it sounds like itself from genre to genre. A beat genre's tempo leans toward the top of its range on a busy mesh and rests near the middle on a quiet one; Holiday's follows the time of day more than the mesh, inside its ballad or swing band.

The samples on these pages are 30 second excerpts rendered offline from the simulated mesh with the [offline tools](../tools.md), on the same Sunday night (F Phrygian), so they compare like for like. Holiday and Fireplace have no sample yet.
