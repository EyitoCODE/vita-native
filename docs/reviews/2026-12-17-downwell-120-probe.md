# Downwell US 1.00: 120 FPS feasibility probe (RP6)

| Probe | Downwell guest flips | Outcome |
| --- | --- | --- |
| Stock game, normal pacing fix | 60.0/s (~16.7 ms) | Baseline; RP6 window already samples near 120 Hz. |
| Runtime set to 120, no game edits | 59.9–60.0/s after startup | Display/vblank selection alone adds no guest frames. |
| Runtime set to 120, all five ROOM step speeds changed from 60 to 120 | ~120/s after startup (~8.3 ms) | Intro progression accelerated; reject as a normal-speed patch. |

The tested GameMaker data has five rooms with 60 steps/s. It carries no standalone GML bytecode in the CODE chunk. The [GameMaker room-speed reference](https://manual.gamemaker.io/beta/en/GameMaker_Language/GML_Reference/Asset_Management/Rooms/room_speed.htm) distinguishes simulation steps from rendering FPS, and the [UndertaleModTool room reader](https://github.com/UnderminersTeam/UndertaleModTool/blob/master/UndertaleModLib/Models/UndertaleRoom.cs) documents the field used by the probe. The five-byte edit advanced startup milestones early: at about 3.3 s the 120-step test showed the credits, while stock still showed the publisher logo at 4.4 s. The controller screen appeared by 5.6 s versus around 8.0 s in the stock run. The runtime’s 1.00× host clock metric does not certify game speed.

No official patch, selector entry, or game asset is included. The optional developer probe writes only a new scratch output from the exact tested stock revision. The RP6 experiment used the isolated QA copy; its original asset, launch file, and test preferences were restored byte-for-byte. A speed-correct native patch would have to separate compiled gameplay steps and drawing, or retime rules and animations and then validate them. Existing 2× frame generation is a separate alternative, not native 120 FPS, and was not verified for this title in this experiment.
