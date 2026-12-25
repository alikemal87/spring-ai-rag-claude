# Kestrel Release Notes

## Kestrel 4.4.0

- New "zones" feature: restrict robots to parts of the warehouse during set hours.
- The fleet console can now export mission history as CSV.
- Missions can contain up to 200 waypoints (previously 100).
- Dropped support for robots running firmware older than 7.0.
- Fixed a bug where robots occasionally reported battery levels above 100 percent.

## Kestrel 4.3.1

- Security fix: API keys are no longer written to the server access logs.
- Fixed a crash in the map editor when deleting a shelf that had a waypoint attached.

## Kestrel 4.3.0

- Introduced mission queueing: send "queue": true to run a mission after the current one ends
  instead of receiving ERR-4002.
- Added webhooks for mission completed, mission failed and robot offline events.
- The default access token lifetime changed from 30 to 60 minutes.
- Heatmaps in the analytics view now refresh every 5 minutes instead of every hour.

## Kestrel 4.2.1

- Fixed robots getting stuck at charging docks after a power outage.
- Improved route planning around narrow aisles; average mission time dropped by about 8 percent.

## Kestrel 4.2.0

- Added support for the Kestrel Heavy robot model with an 18 kilogram payload limit.
- New single sign-on with SAML for enterprise customers.
- The rate limit was raised from 300 to 600 requests per minute per organization.
- Deprecated the v1 missions endpoint; it will be removed in Kestrel 5.0.

## Kestrel 4.1.0

- First release of the analytics view with utilization charts.
- Robots now return to their dock automatically when idle for more than 10 minutes.
