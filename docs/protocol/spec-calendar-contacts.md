# Calendar events and contacts (Band 10)

Status: not yet confirmed on hardware, except where marked.

## 1. Calendar: type 12, `Command.14` (Calendar)

| Sub | Dir | Body |
|---|---|---|
| 1 | P→B | `Calendar.2` = list: `1 repeated CalendarInfo`, `2 bool disabled` |

**CalendarInfo**

| # | Field | Type | Notes |
|---|---|---|---|
| 1 | title | string | |
| 2 | description | string | OpenMemeBand sends it empty (small screen) |
| 3 | location | string | |
| 4 | start | u32 | Unix seconds |
| 5 | end | u32 | Unix seconds |
| 6 | allDay | bool | |
| 7 | minutesBefore | u32 | Minutes before start for the reminder; use the event's first reminder, 0 when there is none |

- The phone sends the **whole list** each time; there are no ids. The band's maximum is not known. OpenMemeBand sends the next 14 days, at most 50 events.
- `disabled = true` with no events turns the band's calendar off / clears it.
- All-day events: Android stores them at UTC midnight. OpenMemeBand sends local midnight. What the band expects is not yet confirmed.
- Whether the band reminds at `start - minutesBefore`, and what 0 means, is not yet confirmed.

## 2. Phonebook: type 21, `Command.23` (Phonebook)

**Phonebook**: `2 string requestedPhoneNumber`, `3 ContactInfo`, `4 ContactList {1 repeated ContactInfo}`. **ContactInfo**: `1 displayName`, `2 phoneNumber`.

| Sub | Dir | Body | Meaning |
|---|---|---|---|
| 2 | B→P | `2` number | The band asks for the name behind a number (call log, dialer) |
| 3 | P→B | `3` ContactInfo | Answer. Send an empty name when the number isn't a contact |
| 5 | P→B | `4` list | Add contacts (not used) |
| 7 | P→B | `4` list | Replace the favourite contacts |

- Limit: up to 10 favourite contacts.
- OpenMemeBand uses the phone's **starred** contacts (first number, primary first). Turning the feature off doesn't touch the band, which may still hold a list set by another app.
- ContactInfo has only a name and a number. There is no per-contact vibration ([spec-vibration.md](spec-vibration.md) §6).

## 3. Note: Google Calendar and Android's shared calendar

On a test phone (Android 17, Google Calendar 2026.44.1), `CalendarContract` held no calendars and no events. Google accounts had calendar sync to the shared provider switched off, and Google Calendar kept its events in its own private storage. So a calendar feed built on `CalendarContract` sends 0 events for Google calendars. It still works for calendars that write to the shared provider (local, Exchange, DAVx5 and similar). OpenMemeBand keeps the phone calendar as its only source for now.
