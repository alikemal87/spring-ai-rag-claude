# Kestrel Fleet API: Error Reference

Kestrel is Fernhill's fictional platform for managing fleets of warehouse robots. Every failed
API call returns a JSON body with an error code of the form ERR-NNNN, a human-readable message
and a request ID. Quote the request ID when contacting support.

## Authentication errors (1xxx)

ERR-1001: The access token is missing. Send it in the Authorization header as a bearer token.

ERR-1002: The access token has expired. Tokens are valid for 60 minutes; request a new one with
your refresh token.

ERR-1003: The refresh token has been revoked, usually because the user changed their password or
an administrator ended their sessions. The user has to sign in again.

ERR-1004: The API key does not have the scope needed for this endpoint. Ask an organization
administrator to add the scope in the developer console.

ERR-1005: Too many failed sign-in attempts. The account is locked for 15 minutes.

## Request errors (2xxx)

ERR-2001: The request body is not valid JSON.

ERR-2002: A required field is missing. The message names the field.

ERR-2003: A field has the wrong type, for example a string where a number is expected.

ERR-2004: The robot ID does not exist in this organization.

ERR-2005: The page size is larger than the maximum of 200 items.

## Rate limiting (3xxx)

ERR-3001: Rate limit exceeded. Each organization may send 600 requests per minute. The response
includes a Retry-After header with the number of seconds to wait.

ERR-3002: Too many concurrent mission uploads. At most 5 uploads may run at the same time.

## Robot and mission errors (4xxx)

ERR-4001: The robot is offline. It has not sent a heartbeat for more than 90 seconds.

ERR-4002: The robot is busy executing another mission. Cancel the active mission or queue the
new one with "queue": true.

ERR-4003: The mission contains a waypoint outside the mapped area.

ERR-4072: The robot's battery is below the 15 percent safety threshold, so it refuses new
missions. It will drive to the nearest charging dock automatically. Wait until the charge is
above 40 percent or assign the mission to another robot.

ERR-4073: The charging dock assigned to the robot is occupied or out of service.

ERR-4080: The payload weight reported by the load sensor exceeds the robot's limit.

ERR-4091: Firmware mismatch: the mission uses a feature that needs a newer firmware version than
the one installed on the robot. Update the robot's firmware from the fleet console.

## Server errors (5xxx)

ERR-5001: Internal server error. Retry with exponential backoff, starting at 1 second.

ERR-5002: The service is undergoing scheduled maintenance. Maintenance windows are announced
on the status page at least 48 hours in advance.

ERR-5003: The map service timed out while computing a route. Retry the request; if it keeps
failing, simplify the mission to fewer than 50 waypoints.
