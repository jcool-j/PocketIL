#!/usr/bin/env python3
"""A small, synthetic GTFS feed for the device chain.

The real ministry feed is the point of the real-data run, but that run needs the
ministry's host to answer a CI runner, and it does not always do so. This feed
exists only so the chain - the tool building on the device, the file it writes,
PocketIL importing it, a route that changes line, the guidance - can still be
proved end to end on an emulator when the ministry is unreachable. It carries no
ministry data at all: two invented lines, twelve invented stops, one timetable.

The two lines meet at a stop pair 80 m apart, which is what makes the route need
a change of line, and the whole thing spans the two points the device test plans
between, so the test's own assertions apply unchanged.
"""
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo
import io
import sys
import zipfile

# The points the device test plans between.
LAT0, LON0 = 32.0735, 34.7795
LAT1, LON1 = 32.1120, 34.8000
MID_LAT = LAT0 + (LAT1 - LAT0) * 0.55
MID_LON = LON0 + (LON1 - LON0) * 0.55
TRANSFER_EAST = 0.0009  # ~80 m at this latitude: inside the transfer radius


def csv(header, rows):
    out = io.StringIO()
    out.write(",".join(header) + "\n")
    for row in rows:
        out.write(",".join(str(value) for value in row) + "\n")
    return out.getvalue()


def main(path):
    stops = []
    for i in range(6):
        t = i / 5
        stops.append(("S5%d" % i, "קו 5 תחנה %d" % (i + 1),
                      "%.6f" % (LAT0 + (MID_LAT - LAT0) * t), "%.6f" % (LON0 + (MID_LON - LON0) * t)))
    for i in range(6):
        t = i / 5
        stops.append(("S18%d" % i, "קו 18 תחנה %d" % (i + 1),
                      "%.6f" % (MID_LAT + (LAT1 - MID_LAT) * t),
                      "%.6f" % (MID_LON + TRANSFER_EAST + (LON1 - MID_LON - TRANSFER_EAST) * t)))

    trips = []
    stop_times = []
    for hour in (7, 8, 9):
        for minute in (0, 20, 40):
            for prefix, offset in (("5", 0), ("18", 8)):
                trip = "T%s_%02d%02d" % (prefix, hour, minute)
                trips.append(("R%s" % prefix, "SVC_WEEKDAY", trip, "", 0, "SH%s" % prefix))
                start = hour * 3600 + (minute + offset) * 60
                ids = [s[0] for s in stops if s[0].startswith("S%s" % prefix)]
                for k, stop in enumerate(ids):
                    at = start + k * 240
                    clock = "%02d:%02d:%02d" % (at // 3600, (at % 3600) // 60, at % 60)
                    stop_times.append((trip, clock, clock, stop, k + 1))

    shapes = []
    for prefix in ("5", "18"):
        for k, stop in enumerate(s for s in stops if s[0].startswith("S%s" % prefix)):
            shapes.append(("SH%s" % prefix, stop[2], stop[3], k + 1))

    first = datetime.now(ZoneInfo("Asia/Jerusalem")).date()
    def day(offset):
        return (first + timedelta(days=offset)).strftime("%Y%m%d")

    files = {
        "agency.txt": csv(["agency_id", "agency_name", "agency_url", "agency_timezone"],
                          [("A1", "פיד בדיקה", "https://example.invalid", "Asia/Jerusalem")]),
        "routes.txt": csv(["route_id", "agency_id", "route_short_name", "route_long_name", "route_type"],
                          [("R5", "A1", "5", "קו בדיקה 5", 3), ("R18", "A1", "18", "קו בדיקה 18", 3)]),
        "stops.txt": csv(["stop_id", "stop_name", "stop_lat", "stop_lon"], stops),
        "trips.txt": csv(["route_id", "service_id", "trip_id", "trip_headsign", "direction_id", "shape_id"],
                         trips),
        "stop_times.txt": csv(["trip_id", "arrival_time", "departure_time", "stop_id", "stop_sequence"],
                              stop_times),
        "calendar.txt": csv(["service_id", "monday", "tuesday", "wednesday", "thursday", "friday",
                             "saturday", "sunday", "start_date", "end_date"],
                            [("SVC_WEEKDAY", 1, 1, 1, 1, 1, 1, 1, day(0), day(24))]),
        # One day removed and one added, so the calendar_dates path is exercised too.
        "calendar_dates.txt": csv(["service_id", "date", "exception_type"],
                                  [("SVC_WEEKDAY", day(12), 2), ("SVC_WEEKDAY", day(25), 1)]),
        "shapes.txt": csv(["shape_id", "shape_pt_lat", "shape_pt_lon", "shape_pt_sequence"], shapes),
    }
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, text in files.items():
            archive.writestr(name, text)
    print("wrote %s: %d stops, %d trips" % (path, len(stops), len(trips)))


if __name__ == "__main__":
    main(sys.argv[1])
