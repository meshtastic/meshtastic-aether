"""Regenerates engine/src/mesh/DemoCrowdData.kt from the meshtastic-mcp `defcon` sim preset.

Run from a meshtastic-mcp checkout, which provides the generator:

    uv run --project <meshtastic-mcp> python scripts/demo-crowd.py > engine/src/mesh/DemoCrowdData.kt

Faker is turned off, so every name comes from the generator's word lists. One hour of the con day is squeezed into
the demo's traffic window, thinned by the demo's pace curve so the crowd swells and settles with the script, and the
venue is moved onto the demo's origin. Environment telemetry is dropped: the script's front owns the weather.
"""

import math
import random
import subprocess
import sys
from pathlib import Path

from meshtastic.protobuf import mesh_pb2, portnums_pb2, telemetry_pb2

from meshtastic_mcp.replay import sim

PRESET = "defcon"
NODES = 300
SEED = 1337
START = 1_754_000_000
HOUR = 9
WINDOW_S = 3600

# DemoScript's traffic window, pace curve and origin.
TRAFFIC_FROM_MS = 12_000
TRAFFIC_UNTIL_MS = 250_000
BUSY_FROM_MS = 100_000
BUSY_UNTIL_MS = 170_000
QUIET_PACE = 3.0
BUSY_PACE = 0.4
ORIGIN_LAT = 45.0
ORIGIN_LON = -93.0

ROWS_PER_CHUNK = 400

KINDS = {
    portnums_pb2.TEXT_MESSAGE_APP: "T",
    portnums_pb2.TEXT_MESSAGE_COMPRESSED_APP: "T",
    portnums_pb2.POSITION_APP: "P",
    portnums_pb2.TELEMETRY_APP: "M",
    portnums_pb2.NODEINFO_APP: "I",
    portnums_pb2.ROUTING_APP: "R",
    portnums_pb2.TRACEROUTE_APP: "U",
    portnums_pb2.NEIGHBORINFO_APP: "N",
}


def pace(at_ms: float) -> float:
    if at_ms <= TRAFFIC_FROM_MS:
        return QUIET_PACE
    if at_ms < BUSY_FROM_MS:
        return QUIET_PACE + (BUSY_PACE - QUIET_PACE) * (at_ms - TRAFFIC_FROM_MS) / (BUSY_FROM_MS - TRAFFIC_FROM_MS)
    if at_ms <= BUSY_UNTIL_MS:
        return BUSY_PACE
    span = TRAFFIC_UNTIL_MS - BUSY_UNTIL_MS
    return min(QUIET_PACE, BUSY_PACE + (QUIET_PACE - BUSY_PACE) * (at_ms - BUSY_UNTIL_MS) / span)


def is_environment(p: mesh_pb2.MeshPacket) -> bool:
    if p.decoded.portnum != portnums_pb2.TELEMETRY_APP:
        return False
    t = telemetry_pb2.Telemetry()
    try:
        t.ParseFromString(p.decoded.payload)
    except Exception:
        return False
    return t.HasField("environment_metrics")


def kotlin_string(s: str) -> str:
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$") + '"'


def main() -> None:
    sim._get_faker = lambda: None
    cap = sim.generate(nodes=NODES, days=1, start=START, seed=SEED, profile=PRESET)
    venue = sim.PRESETS[PRESET]["venue"]
    lon_scale = math.cos(math.radians(venue["lat"])) / math.cos(math.radians(ORIGIN_LAT))

    known = {n.num: n for n in cap.nodes}
    node_rows: list[str] = []
    index: dict[int, int] = {}

    # A sender the node DB never named (most encrypted traffic at a con) joins as a bare number with no position.
    def idx(num: int) -> int:
        if num not in index:
            index[num] = len(node_rows)
            n = known.get(num)
            if n is None:
                node_rows.append(f"{num}\t\t\t\t\t")
            else:
                name = (n.long_name or "").replace("\t", " ")
                lat = lon = ""
                if n.lat_i is not None and n.lon_i is not None:
                    lat = round((ORIGIN_LAT + (n.lat_i / 1e7 - venue["lat"])) * 1e6)
                    lon = round((ORIGIN_LON + (n.lon_i / 1e7 - venue["lon"]) * lon_scale) * 1e6)
                node_rows.append(f"{num}\t{name}\t{n.role or 'CLIENT'}\t{n.hw_model or ''}\t{lat}\t{lon}")
        return index[num]

    for n in cap.nodes:
        idx(n.num)

    t0 = START + HOUR * 3600
    span_ms = TRAFFIC_UNTIL_MS - TRAFFIC_FROM_MS
    rnd = random.Random(SEED)
    rows = []
    for t, raw, _ in cap.window(t0, t0 + WINDOW_S):
        p = mesh_pb2.MeshPacket.FromString(raw)
        frm = getattr(p, "from")
        if frm in (0, 0xFFFFFFFF):
            continue
        # The capture stamps whole seconds; spread each second's packets across it.
        at = TRAFFIC_FROM_MS + ((t - t0) + rnd.random()) / WINDOW_S * span_ms
        if rnd.random() > BUSY_PACE / pace(at):
            continue
        decoded = p.HasField("decoded")
        if decoded and is_environment(p):
            continue
        kind = KINDS.get(p.decoded.portnum, "O") if decoded else "E"
        hops = -1 if p.hop_start == 0 else max(0, p.hop_start - p.hop_limit)
        size = len(p.decoded.payload) if decoded else len(p.encrypted)
        text = len(p.decoded.payload.decode("utf-8", "replace")) if kind == "T" else -1
        channel = p.channel if decoded else -1
        snr = round(p.rx_snr * 4) if (p.rx_snr or p.rx_rssi) else "-"
        rssi = p.rx_rssi or "-"
        relay = p.relay_node & 0xFF
        extra = ""
        if kind == "U":
            rd = mesh_pb2.RouteDiscovery.FromString(p.decoded.payload)
            ends = (p.to, frm) if p.decoded.request_id else (frm, p.to)
            path = [ends[0], *rd.route, ends[1]]
            path = [x for x in path if x not in (0, 0xFFFFFFFF)]
            if len(path) >= 2:
                extra = " " + ",".join(str(idx(x)) for x in path)
        elif kind == "N":
            ni = mesh_pb2.NeighborInfo.FromString(p.decoded.payload)
            reporter = ni.node_id or frm
            heard = [x.node_id for x in ni.neighbors if x.node_id not in (0, reporter)]
            if heard:
                extra = " " + ",".join(str(idx(x)) for x in [reporter, *dict.fromkeys(heard)])
        rows.append(
            f"{round(at)} {idx(frm)} {kind} {snr} {rssi} {hops} {int(p.via_mqtt)} {size} {channel} {text} {relay}"
            + extra
        )

    out = sys.stdout
    out.write("package org.meshtastic.aether.mesh\n\n")
    out.write("// Generated by scripts/demo-crowd.py; do not edit.\n")
    commit = subprocess.run(
        ["git", "-C", str(Path(sim.__file__).parent), "rev-parse", "--short", "HEAD"],
        capture_output=True, text=True, check=False,
    ).stdout.strip() or "unknown"
    out.write(f"// meshtastic-mcp {commit}, sim preset {PRESET}, {NODES} nodes, seed {SEED}, hour {HOUR} from {START}.\n\n")
    out.write("/** The crowd's nodes: number, name, role, hardware and position in microdegrees, tab-separated. */\n")
    out.write("internal val DEMO_CROWD_NODES: List<String> = listOf(\n")
    for r in node_rows:
        out.write(f"    {kotlin_string(r)},\n")
    out.write(")\n\n")
    chunks = [rows[i : i + ROWS_PER_CHUNK] for i in range(0, len(rows), ROWS_PER_CHUNK)]
    for c, chunk in enumerate(chunks):
        out.write(f"private val PACKETS_{c}: List<String> = listOf(\n")
        for r in chunk:
            out.write(f"    {kotlin_string(r)},\n")
        out.write(")\n\n")
    out.write(
        "/**\n * The crowd's packets in time order, space-separated: offset ms, sender index, kind, SNR in quarter dB, RSSI,\n"
        " * hops taken, via MQTT, payload bytes, channel, text length, relay byte, then a traceroute's path or a\n"
        " * neighbor report's reporter and neighbors as sender indexes. `-` or -1 is unknown.\n */\n"
    )
    joined = " + ".join(f"PACKETS_{c}" for c in range(len(chunks))) or "emptyList()"
    out.write(f"internal val DEMO_CROWD_PACKETS: List<String> = {joined}\n")
    print(f"nodes {len(node_rows)} packets {len(rows)}", file=sys.stderr)


if __name__ == "__main__":
    main()
