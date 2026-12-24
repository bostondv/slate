"""Loop an MPEG-TS clip forever with monotonic timestamps, so a finite file behaves like a live feed."""

PACKET = 188
WRAP = 1 << 33  # PTS/DTS/PCR base are 33-bit


def _read_ts(b, i):
    return ((b[i] >> 1) & 7) << 30 | b[i + 1] << 22 | (b[i + 2] >> 1) << 15 | b[i + 3] << 7 | b[i + 4] >> 1


def _write_ts(b, i, value):
    b[i] = (b[i] & 0xF1) | ((value >> 30) & 7) << 1
    b[i + 1] = (value >> 22) & 0xFF
    b[i + 2] = ((value >> 15) & 0x7F) << 1 | 1
    b[i + 3] = (value >> 7) & 0xFF
    b[i + 4] = (value & 0x7F) << 1 | 1


class TsLoop:
    def __init__(self, data, duration_s):
        self.data = data
        self.duration_s = duration_s
        self.ticks = int(duration_s * 90000)
        self.stamps = []  # (offset, kind) kind: "pcr" or "ts"
        self.counters = []  # offsets of packet byte 3, with its pid
        per_pid = {}
        for start in range(0, len(data) - PACKET + 1, PACKET):
            if data[start] != 0x47:
                raise ValueError("not an MPEG-TS stream")
            pid = (data[start + 1] & 0x1F) << 8 | data[start + 2]
            flags = data[start + 3]
            has_adaptation, has_payload = flags & 0x20, flags & 0x10
            if has_payload:
                per_pid[pid] = per_pid.get(pid, 0) + 1
                self.counters.append((start + 3, pid))
            payload = start + 4
            if has_adaptation:
                length = data[start + 4]
                if length >= 7 and data[start + 5] & 0x10:
                    self.stamps.append((start + 6, "pcr"))
                payload += 1 + length
            if has_payload and data[start + 1] & 0x40 and data[payload:payload + 3] == b"\x00\x00\x01":
                pts_dts = data[payload + 7] >> 6
                if pts_dts & 2:
                    self.stamps.append((payload + 9, "ts"))
                if pts_dts == 3:
                    self.stamps.append((payload + 14, "ts"))
        self.per_pid = per_pid

    def pass_bytes(self, n):
        """The clip as it should appear on its n-th repeat."""
        if n == 0:
            return self.data
        out = bytearray(self.data)
        shift = n * self.ticks
        for offset, kind in self.stamps:
            if kind == "ts":
                _write_ts(out, offset, (_read_ts(out, offset) + shift) % WRAP)
            else:
                base = int.from_bytes(out[offset:offset + 5], "big") >> 7
                rest = out[offset + 4] & 0x7F
                value = ((base + shift) % WRAP) << 7 | rest
                out[offset:offset + 5] = value.to_bytes(5, "big")
        for offset, pid in self.counters:
            out[offset] = (out[offset] & 0xF0) | ((out[offset] + n * self.per_pid[pid]) & 0x0F)
        return bytes(out)
