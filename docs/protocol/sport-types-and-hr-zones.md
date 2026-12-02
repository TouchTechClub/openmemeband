# Sport types, GPS sports and heart-rate zones (Band 10)

The band's sport codes, which workouts get the phone's location, and how OpenMemeBand shows heart-rate zones. The sport table is `app/.../health/SportCodes.kt` and `Sports.kt`; the zone logic is `app/.../ui/workouts/HeartZones.kt`.

## 1. The band asks for location at the start of every workout

- The band sends 8/30 (WorkoutOpen, [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §7) at the start of **every** workout, not only outdoor ones. A strength workout triggers it too (**Confirmed on a Band 10**).
- If the phone streams its location for every 8/30, an indoor or strength workout ends up with a "route", and the band may store the phone's fixes in that workout's GPS file.
- So OpenMemeBand answers 8/30 for a sport without a route with code 0 and no location, and starts location only for GPS sports (§2).
- After sync, stored phone points are attached only to GPS-sport workouts. The workout detail screen, GPX/TCX export and Health Connect ignore stored points for other workouts. Distance and pace are shown only for sports where they mean something, and km splits need both a distance sport and a real route.

## 2. GPS sports

OpenMemeBand decides by the workout's **file subtype** (the layout family), not the exact sport code:

- GPS: file subtypes 1, 2, 4, 5, 6, 10, 15, 17, 21, 22, 23, 24 and 25, plus sport code 1001 (outdoor rock climbing) whatever its subtype. These are the outdoor layout families ([spec-activity-sync.md](spec-activity-sync.md) §2.4). Only these get the phone's location, and only these show a route afterwards.
- In 8/30 the band sends the sport code in field 1; the same rule is applied to that number.

## 3. Sport codes

The band's sport codes, as sent in workout summary field 65 ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §3.4). Codes 1–25 are also the file subtypes; for subtypes 18–24 the subtype names a layout family rather than one sport. The names are the ones OpenMemeBand shows.

- **1–25:** 1 Outdoor run, 2 Outdoor walk, 3 Treadmill, 4 Trekking, 5 Trail run, 6 Outdoor cycling, 7 Indoor cycling, 8 Freestyle, 9 Pool swim, 10 Open water swim, 11 Elliptical, 12 Yoga, 13 Rowing machine, 14 Jump rope, 15 Hiking, 16 HIIT, 17 Triathlon, 18 Ball sport (family), 19 Basketball (family), 20 Golf (family), 21 Skiing (family), 22 outdoor workout with steps (family), 23 outdoor workout without steps (family), 24 Rock climbing (family), 25 Underwater diving.
- **100–118 water:** 100 Sailing, 101 Paddleboarding, 102 Water polo, 103 Water sports, 104 Water skiing, 105 Kayaking, 106 Rafting, 107 Rowing, 108 Powerboating, 109 Finswimming, 110 Diving, 111 Artistic swimming, 112 Snorkeling, 113 Kitesurfing, 114 Flowriding, 115 Dragon boat, 116 Free diving, 117 Scuba diving, 118 Gauge diving.
- **200–207 outdoor:** 200 Rock climbing, 201 Skateboarding, 202 Roller skating, 203 Parkour, 204 ATV, 205 Paragliding, 206 BMX, 207 Race walk.
- **300–333, 399 fitness:** 300 Stair climber, 301 Stair climbing, 302 Stepper, 303 Core training, 304 Flexibility, 305 Pilates, 306 Gymnastics, 307 Stretching, 308 Strength training, 309 Cross training, 310 Aerobics, 311 Physical training, 312 Wall ball, 313 Dumbbell, 314 Barbell, 315 Weightlifting, 316 Deadlift, 317 Burpee, 318 Sit-ups, 319 Functional training, 320 Upper body, 321 Lower body, 322 Abs, 323 Back, 324 Spinning, 325 Air walker, 326 Step aerobics, 327 Horizontal bar, 328 Parallel bars, 329 Mass gymnastics, 330 Cardio combat, 331 Battle rope, 332 Aerobic combo, 333 Indoor walking; 399 Indoor fitness.
- **400–412, 499 dance:** 400 Square dancing, 401 Belly dance, 402 Ballet, 403 Street dance, 404 Zumba, 405 Folk dance, 406 Jazz dance, 407 Latin dance, 408 Hip hop, 409 Pole dance, 410 Breaking, 411 Ballroom dance, 412 Modern dance; 499 Dance.
- **500–511 combat:** 500 Boxing, 501 Wrestling, 502 Martial arts, 503 Tai chi, 504 Muay Thai, 505 Judo, 506 Taekwondo, 507 Karate, 508 Kickboxing, 509 Kendo, 510 Fencing, 511 Jujitsu.
- **600–627 ball:** 600 Soccer, 601 Basketball, 602 Volleyball, 603 Baseball, 604 Softball, 605 American football, 606 Hockey, 607 Table tennis, 608 Badminton, 609 Tennis, 610 Cricket, 611 Handball, 612 Bowling, 613 Squash, 614 Billiards, 615 Shuttlecock, 616 Beach soccer, 617 Beach volleyball, 618 Sepak takraw, 619 Golf, 620 Table football, 621 Futsal, 622 Hacky sack, 623 Bocce, 624 Jai alai, 625 Gateball, 626 Dodgeball, 627 Shuffleboard.
- **700–710 winter:** 700 Ice skating, 701 Curling, 702 Other winter sports, 703 Snowmobile, 704 Ice hockey, 705 Bobsleigh, 706 Sledding, 707 Indoor ice skating, 708 Snowboarding, 709 Skiing, 710 Cross-country skiing.
- **800–812 leisure:** 800 Archery, 801 Darts, 802 Horse riding, 803 Tug of war, 804 Hula hoop, 805 Kite flying, 806 Fishing, 807 Frisbee, 808 Shuttlecock kicking, 809 Swinging, 810 Motion-sensing game, 811 Esports, 812 Just Dance.
- **900–904 mind sports:** 900 Chess, 901 Checkers, 902 Go, 903 Bridge, 904 Board game.
- **Others:** 1000 Indoor rock climbing, 1001 Outdoor rock climbing, 10000 Equestrian, 10001 Athletics, 10002 Auto racing.

An unknown code inside one of the ranges gets the range's generic name ("Water sport", "Fitness", "Dance", …).

OpenMemeBand's own grouping for the Workouts tab is outdoor distance, indoor cardio, strength, ball, water, mind and body, winter and other. Each sport also has a Health Connect exercise type and a GPX/TCX sport type in `SportCodes.kt`.

## 4. Heart-rate zones

### 4.1 What the band sends

- A workout summary carries the band's **time in five HR zones** (fields 30–34, highest zone first: extreme, anaerobic, aerobic, fat burn, warm-up), in seconds.
- From newer summary versions it also carries each zone's **lower limit** in bpm (fields 158–162, same order; FreeTraining from v11, the outdoor families from v7).
- Field 91 is the **zone method** set on the band: 0 % of max HR, 1 % of heart-rate reserve, 2 custom, 3 lactate threshold.

### 4.2 What OpenMemeBand shows

- **Band zones first.** When the summary has zone times, the app shows them as they are and does not recount them. When it also has the five lower limits (rising), they set each zone's range.
- **Otherwise the app counts zones from the per-second HR** in the details file:
  - with the band's lower limits when the summary has them;
  - else by **% of max HR**, where max HR is the profile's override, or else **220 − age** (kept within 100–220).
- Zone of a bpm by % of max HR, with p = bpm × 100 / max HR: p > 90 extreme, p > 80 anaerobic, p > 70 aerobic, p > 60 fat burning, p ≥ 50 warm-up, else below the zones.
- Ranges shown for % of max HR (both ends included, m = max HR, ⌊⌋ = truncation): warm-up ⌊0.5m⌋–⌊0.6m⌋, fat burning ⌊0.6m⌋+1–⌊0.7m⌋, aerobic ⌊0.7m⌋+1–⌊0.8m⌋, anaerobic ⌊0.8m⌋+1–⌊0.9m⌋, extreme ⌊0.9m⌋+1–m.
- When counting from samples, a gap between two readings counts at most 30 s (90 s when the workout's HR comes from the once-a-minute daily readings instead of a details file).
- Shares are of the workout duration, or of the zones' total when the duration is 0.
- The HR chart is coloured by zone: at the band's limits when known, else at 60/70/80/90 % of max HR.
- Zone names follow the method in field 91: generic names for % of max HR, running-style names (easy, marathon, threshold, anaerobic, interval) for heart-rate reserve, "Zone 1"–"Zone 5" for custom zones, and warm-up / aerobic / lactate threshold / anaerobic names for lactate-threshold zones.
