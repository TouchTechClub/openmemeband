# Navigate maneuver IDs

English examples are matcher hints. Match the current action before any “then” clause. Prefer fork, ramp, roundabout, arrival and qualified turn phrases over a bare direction. Use the route’s traffic side for roundabouts (clockwise in India). Prefer an explicit exit number when supplied. Accept word ordinals as well as digits. A plain “Make a U-turn” normally uses the median side (right in India, left in right-hand traffic). For “Take the exit toward …” without a side, ambiguous road names, unknown traffic side where needed, and unsupported exits, retain the notification grid.

| ID | Applies to | Example instruction |
| --- | --- | --- |
| `straight` | Continue straight | Continue straight onto … |
| `turn-left` | Square turn | Turn left onto … |
| `turn-right` | Square turn | Turn right onto … |
| `slight-left` | Gentle turn | Slight left onto … |
| `slight-right` | Gentle turn | Slight right onto … |
| `sharp-left` | Acute turn | Sharp left onto … |
| `sharp-right` | Acute turn | Sharp right onto … |
| `uturn-left` | Reverse direction on the indicated side | Make a U-turn to the left |
| `uturn-right` | Reverse direction on the indicated side | Make a U-turn to the right |
| `keep-left` | Move over while continuing ahead | Keep left to stay on … |
| `keep-right` | Move over while continuing ahead | Keep right to stay on … |
| `fork-left` | Choose the indicated branch | Keep left at the fork |
| `fork-right` | Choose the indicated branch | Keep right at the fork |
| `ramp-left` | Take a sided ramp or exit | Take the exit on the left toward … |
| `ramp-right` | Take a sided ramp or exit | Take the exit on the right toward … |
| `merge` | Join another road | Merge onto … |
| `roundabout-cw-left` | Roundabout with an explicit exit direction | At the roundabout, turn left |
| `roundabout-cw-straight` | Roundabout with an explicit exit direction | At the roundabout, go straight |
| `roundabout-cw-right` | Roundabout with an explicit exit direction | At the roundabout, turn right |
| `roundabout-cw-uturn` | Roundabout with an explicit exit direction | At the roundabout, make a U-turn |
| `roundabout-cw-exit-1` | Numbered roundabout exit | At the roundabout, take the 1st exit onto … |
| `roundabout-cw-exit-2` | Numbered roundabout exit | At the roundabout, take the 2nd exit onto … |
| `roundabout-cw-exit-3` | Numbered roundabout exit | At the roundabout, take the 3rd exit onto … |
| `roundabout-cw-exit-4` | Numbered roundabout exit | At the roundabout, take the 4th exit onto … |
| `roundabout-cw-exit-5` | Numbered roundabout exit | At the roundabout, take the 5th exit onto … |
| `roundabout-cw-exit-6` | Numbered roundabout exit | At the roundabout, take the 6th exit onto … |
| `roundabout-cw-exit-7` | Numbered roundabout exit | At the roundabout, take the 7th exit onto … |
| `roundabout-cw-exit-8` | Numbered roundabout exit | At the roundabout, take the 8th exit onto … |
| `roundabout-ccw-right` | Roundabout with an explicit exit direction | At the roundabout, turn right |
| `roundabout-ccw-straight` | Roundabout with an explicit exit direction | At the roundabout, go straight |
| `roundabout-ccw-left` | Roundabout with an explicit exit direction | At the roundabout, turn left |
| `roundabout-ccw-uturn` | Roundabout with an explicit exit direction | At the roundabout, make a U-turn |
| `roundabout-ccw-exit-1` | Numbered roundabout exit | At the roundabout, take the 1st exit onto … |
| `roundabout-ccw-exit-2` | Numbered roundabout exit | At the roundabout, take the 2nd exit onto … |
| `roundabout-ccw-exit-3` | Numbered roundabout exit | At the roundabout, take the 3rd exit onto … |
| `roundabout-ccw-exit-4` | Numbered roundabout exit | At the roundabout, take the 4th exit onto … |
| `roundabout-ccw-exit-5` | Numbered roundabout exit | At the roundabout, take the 5th exit onto … |
| `roundabout-ccw-exit-6` | Numbered roundabout exit | At the roundabout, take the 6th exit onto … |
| `roundabout-ccw-exit-7` | Numbered roundabout exit | At the roundabout, take the 7th exit onto … |
| `roundabout-ccw-exit-8` | Numbered roundabout exit | At the roundabout, take the 8th exit onto … |
| `destination` | Arrival | Your destination is on the left / right |
| `depart` | Initial heading | Head north on … |
