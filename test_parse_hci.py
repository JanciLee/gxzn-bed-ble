"""Synthetic H4 records. No hardware or captured traffic required."""
import json
import struct
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import parse_hci as hci


PEER = "00:11:22:33:44:55"
ADDRESS = bytes.fromhex(PEER.replace(":", ""))[::-1]


def capture(*packets):
    data = bytearray(hci.HEADER)
    for index, (direction, packet) in enumerate(packets):
        data.extend(hci.RECORD.pack(len(packet), len(packet), direction, 0, hci.SNOOP_OFFSET + index))
        data.extend(packet)
    return bytes(data)


def advertisement(address=ADDRESS):
    payload = b"\x09\x090000XXXX"
    report = b"\x02\x01\x00\x00" + address + bytes([len(payload)]) + payload + b"\xc0"
    return 1, b"\x04\x3e" + bytes([len(report)]) + report


def connected():
    return 1, b"\x04\x3e\x13\x01\x00\x01\x00\x00\x00" + ADDRESS + bytes(7)


def att(hex_data, direction=1):
    pdu = bytes.fromhex(hex_data)
    return direction, struct.pack("<BHHHH", 2, 1, len(pdu) + 4, len(pdu), 4) + pdu


class ParserTest(unittest.TestCase):
    def test_gatt_discovery_nondefault_handles(self):
        data = capture(advertisement(), connected(), att("11 06 3000 3600 f1ff"),
                       att("09 07 3100 10 3200 f2ff 3400 08 3500 f3ff"),
                       att("12 3500 424c452c51", 0), att("13"), att("1b 3200 a8 1c00 f401"))
        session, = hci.analyze(data, name="0000XXXX")["sessions"]
        self.assertEqual(session["inferredHandles"], [])
        write, reply, position = session["att"][-3:]
        self.assertEqual(write["decoded"]["command"], "Q")
        self.assertEqual(write["responseRecord"], reply["record"])
        self.assertEqual(position["decoded"], {"type": "A8", "headRaw": 28, "legRaw": 500})
        self.assertEqual(hci.analyze(data, peer=PEER)["sessions"], [session])

    def test_ambiguous_name_and_unknown_peer(self):
        data = capture(advertisement(), advertisement(bytes(6)), connected())
        with self.assertRaises(ValueError):
            hci.analyze(data, name="0000XXXX")
        with self.assertRaises(ValueError):
            hci.analyze(data, peer="00:00:00:00:00:00")

    def test_anonymous_session(self):
        data = capture(att("1b 1200 a10800000000000c" + "00" * 12))
        result = hci.analyze(data)
        self.assertIsNone(result["address"])
        session, = result["sessions"]
        self.assertTrue(session["midstream"])
        self.assertEqual(session["att"][0]["decoded"]["volume"], 4)
        with self.assertRaises(ValueError):
            hci.analyze(data, peer=PEER)

    def test_cli_output_and_verify(self):
        with tempfile.TemporaryDirectory() as folder:
            source = Path(folder) / "demo.log"
            source.write_bytes(capture(att("1b 1200 a8 0100 0200")))
            output = source.with_suffix(".json")
            cmd = [sys.executable, "-B", str(Path(hci.__file__)), str(source), "--output", str(output)]
            subprocess.run(cmd, check=True, capture_output=True)
            self.assertEqual(json.loads(output.read_text(encoding="utf-8"))["records"], 1)
            subprocess.run(cmd + ["--verify"], check=True, capture_output=True)
            self.assertNotEqual(subprocess.run(cmd, capture_output=True).returncode, 0)


if __name__ == "__main__":
    unittest.main()
