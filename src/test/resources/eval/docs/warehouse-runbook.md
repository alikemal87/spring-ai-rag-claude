# Warehouse Operations Runbook

Procedures for operators supervising Kestrel robots at Fernhill's fictional test warehouse.

## Start of shift

1. Check the fleet console for robots in a fault state and clear resolved faults.
2. Walk the main aisles and remove any obstacles left on the floor.
3. Confirm that all charging docks show a green status light.
4. Verify that the emergency stop at each loading bay works by pressing and releasing it.

## Emergency stop

Any person may press a robot's emergency stop button or a wall-mounted stop at any time. Pressing
a wall-mounted stop halts every robot in that zone. To resume, an operator must find and fix the
cause, release the stop and then confirm the restart in the fleet console. Every emergency stop
must be logged in the incident sheet before the end of the shift, with the time, the zone and
the reason.

## A robot reports a fault

If a robot shows a red status light, first check the fleet console for the error code. For
battery faults, send the robot to a dock manually. For a stuck robot, switch it to manual mode
with the handheld controller and drive it to the service area. Never lift or push a robot while
it is in automatic mode. If the same robot faults three times in one shift, take it out of
service and open a maintenance ticket.

## Charging dock maintenance

Clean the charging contacts on every dock once a week with a dry cloth. Replace the contact pads
every six months or sooner if they show burn marks. A dock that fails to charge a robot twice in
a row must be marked out of service in the fleet console.

## End of shift

Send all idle robots to their docks, check that no mission is still queued for the night unless
it was planned, and hand over open incidents to the next shift lead in writing.

## Power outage

During a power outage, robots stop safely in place and run on battery. When power returns,
restart the site controller first, wait until it reports "ready", and only then release robots.
Releasing robots before the controller is ready can leave them unable to find their docks.
