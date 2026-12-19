'''Offline H4 btsnoop analysis for FFF1 bed frames. Keep input and output private.'''

import argparse
import base64
import hashlib
import json
import re
import struct
import zlib
from collections import Counter
from datetime import datetime, timedelta, timezone
from pathlib import Path
from uuid import UUID
from zipfile import ZipFile


EPOCH = datetime(1970, 1, 1, tzinfo=timezone.utc)
SNOOP_OFFSET = 0x00DC_DDB3_0F2F_8000
RECORD = struct.Struct('>IIIIQ')
HEADER = struct.pack('>8sII', b'btsnoop\0', 1, 1002)
SUMMARY_RECORD = struct.Struct('<HHQB')


def stamp(micros):
    return (EPOCH + timedelta(microseconds=micros)).isoformat(timespec='microseconds')


def u16(data, offset=0):
    return struct.unpack_from('<H', data, offset)[0]


def address(data):
    return data[::-1].hex(':').upper()


def uuid(data):
    if len(data) == 16:
        return str(UUID(bytes=data[::-1])).upper()
    return data[::-1].hex().upper()


def convert_summary(report):
    section = report.split(b'--- BEGIN:BTSNOOP_LOG_SUMMARY', 1)[1].split(b'--- END:', 1)[0]
    blob = base64.b64decode(section.split(b'\n', 1)[1])
    version, end = struct.unpack_from('<BQ', blob)
    if version != 2:
        raise ValueError(f'Expected Android BTSNOOP_LOG_SUMMARY v2, got {version}')
    raw = zlib.decompress(blob[9:])
    packets = []
    offset = 0
    kinds = {0x10: (4, 3), 0x11: (2, 1), 0x20: (1, 2), 0x21: (2, 0)}
    while offset < len(raw):
        size, original, delta, kind = SUMMARY_RECORD.unpack_from(raw, offset)
        offset += SUMMARY_RECORD.size
        packet_type, flags = kinds[kind]
        packet = bytes([packet_type]) + raw[offset:offset + size - 1]
        if len(packet) != size or size > original:
            raise ValueError('Invalid summary packet lengths')
        packets.append((original, size, flags, delta, packet))
        offset += size - 1
    timestamp = SNOOP_OFFSET + end - sum(row[3] for row in packets)
    result = bytearray(HEADER)
    for original, size, flags, delta, packet in packets:
        timestamp += delta
        result.extend(RECORD.pack(original, size, flags, 0, timestamp))
        result.extend(packet)
    return bytes(result)


def read_capture(path):
    if path.suffix.lower() != '.zip':
        return path.read_bytes()
    with ZipFile(path) as archive:
        native = [entry for entry in archive.namelist()
                  if re.fullmatch(r'btsnoop[^/]*\.log', Path(entry).name, re.I)]
        if len(native) == 1:
            return archive.read(native[0])
        if native:
            raise ValueError('Multiple Bluetooth logs in archive, select one manually')
        for entry in archive.namelist():
            if entry.lower().endswith('.txt'):
                report = archive.read(entry)
                if b'--- BEGIN:BTSNOOP_LOG_SUMMARY' in report:
                    return convert_summary(report)
    raise ValueError('No H4 log or Android snoop summary in archive')


def records(data):
    if data[:16] != HEADER:
        raise ValueError('Expected btsnoop v1 H4 (1002)')
    offset = 16
    number = 0
    while offset < len(data):
        number += 1
        if len(data) - offset < RECORD.size:
            raise ValueError(f'Incomplete btsnoop record header #{number}')
        original, size, flags, drops, timestamp = RECORD.unpack_from(data, offset)
        offset += RECORD.size
        if not size or original < size or offset + size > len(data):
            raise ValueError(f'Corrupt btsnoop record {number}')
        yield number, timestamp - SNOOP_OFFSET, flags & 1, original, data[offset:offset + size]
        offset += size


def advertisements(entries):
    for number, micros, _, _, packet in entries:
        if len(packet) < 5 or packet[:2] != b'\x04\x3e' or packet[3] not in (2, 13):
            continue
        extended = packet[3] == 13
        offset = 5
        for _ in range(packet[4]):
            report = packet[offset:]
            base = 2 if extended else 1
            header = 24 if extended else 9
            if len(report) < header:
                break
            length = report[header - 1]
            if len(report) < header + length + (not extended):
                break
            payload = report[header:header + length]
            rssi = report[13 if extended else header + length]
            offset += header + length + (not extended)
            fields = []
            position = 0
            while position < length and payload[position]:
                stop = position + 1 + payload[position]
                if stop > length or stop <= position + 1:
                    break
                fields.append((payload[position + 1], payload[position + 2:stop]))
                position = stop
            peer = address(report[base + 1:base + 7])
            name = next((value.decode('utf-8', 'replace') for kind, value in fields if kind in (8, 9)), None)
            yield {'record': number, 'time': stamp(micros), 'address': peer, 'name': name,
                   'addressType': report[base], 'eventType': u16(report) if extended else report[0],
                   'rssi': rssi - 256 if rssi > 127 else rssi, 'raw': payload.hex().upper(),
                   'hci': packet.hex().upper()}


def parameters(raw):
    interval, latency, timeout = struct.unpack_from('<HHH', raw)
    return {'intervalMs': interval * 1.25, 'latency': latency, 'timeoutMs': timeout * 10}


ATT_NAMES = {
    1: 'Error Response', 2: 'Exchange MTU Request', 3: 'Exchange MTU Response',
    4: 'Find Information Request', 5: 'Find Information Response',
    8: 'Read By Type Request', 9: 'Read By Type Response', 10: 'Read Request', 11: 'Read Response',
    16: 'Read By Group Type Request', 17: 'Read By Group Type Response',
    18: 'Write Request', 19: 'Write Response', 0x52: 'Write Command',
    0x1B: 'Notification', 0x1D: 'Indication', 0x1E: 'Confirmation',
}


COMMANDS = {
    'Q': '查询状态', 'G': '氛围灯', 'M': '语音提示', 'e': '一键躺平',
    'a': '头部升', 'b': '头部降', 'c': '腿部升', 'd': '腿部降', 'rL': '自动止鼾',
    'oL': '哄睡模式', 'jL': '观影模式', 'nL': '血液循环', 'kL': '瑜伽模式',
    'mL': '孕妈模式', 'lL': '零重力', 'iL': '止鼾模式', 'qL': '助起模式',
    'V': '三色灯调光', 'w8': '音乐模式', 'w6': '上一首', 'w7': '下一首',
    'w3': '播放/暂停', 'w1': '音量加', 'w2': '音量减', 'P': '校时',
    'pL1': '定时唤醒', 'pL0': '取消唤醒', 'J': '配网',
    'uL': '自定义1左', 'vL': '自定义2左', 'uR': '自定义1右', 'vR': '自定义2右',
    'fL': '加热左', 'fR': '加热右', 'h': '调温左', 'H': '调温右',
    'LL': '加热定时左', 'LR': '加热定时右',
}
A1_BITS = {
    1: {0: 'lie', 1: 'wakeTimer', 3: 'voice', 4: 'lieR', 6: 'heartConnected', 7: 'heartConnectedR'},
    2: {0: 'blood', 1: 'zeroGravity', 2: 'sleep', 3: 'autoAntiSnore',
        4: 'bloodR', 5: 'zeroGravityR', 6: 'sleepR'},
    3: {0: 'pregnant', 1: 'tv', 4: 'pregnantR', 5: 'tvR', 7: 'wifiOnline'},
    4: {6: 'heat', 7: 'heatR'},
    5: {0: 'light', 1: 'antiSnore', 2: 'antiSnoreR', 3: 'yoga', 7: 'yogaR'},
    6: {4: 'customModeL', 5: 'customModeR', 6: 'customModeLL', 7: 'customModeRR'},
    7: {3: 'playPause', 5: 'bluetoothMusic', 6: 'helpUp'},
    8: {0: 'halfHourL', 4: 'halfHourR'},
}
PROBE_CODES = {201: '探头开路', 202: '探头短路', 203: '无加热配置'}


def decode_status(value):
    fields = {name: bool(value[index] & (1 << bit))
              for index, bits in A1_BITS.items() if index < len(value) for bit, name in bits.items()}
    if len(value) < 20:
        return fields
    fields.update(volume=value[7] & 7, unparsed13to15=value[13:16].hex().upper())
    for index, side in enumerate(('L', 'R')):
        probe = value[11 + index]
        fields['setTemperature' + side] = value[9 + index]
        fields['probe' + side] = PROBE_CODES.get(probe, probe)
        fields['timerHours' + side] = (value[16] >> (4 * index)) & 15
        fields['addHeatingHours' + side] = (value[17] >> (4 * index)) & 15
        fields['addHeatingMinutes' + side] = value[18 + index]
    return fields


def decode_bed(event, value, rx, tx):
    if event['opcode'] in ('12', '52') and event['handle'] == tx and event['direction'] == 'tx':
        if not event['missing'] and value.startswith(b'BLE,'):
            code, separator, params = value[4:].partition(b',')
            command = code.decode('ascii', errors='replace')
            decoded = {'command': command, 'label': COMMANDS.get(command, '未知')}
            if separator and command != 'J':
                decoded['params'] = params.decode('ascii', errors='replace')
            event['decoded'] = decoded
    elif event['opcode'] in ('1B', '1D') and event['handle'] == rx and event['direction'] == 'rx':
        if value[:1] == b'\xA8' and event['valueLength'] == len(value) == 5:
            event['decoded'] = {'type': 'A8', 'headRaw': u16(value, 1), 'legRaw': u16(value, 3)}
        elif value[:1] == b'\xA8' and event['valueLength'] == 5 and len(value) >= 3:
            event['candidateHeadRaw'] = u16(value, 1)
            event['decoded'] = {'type': 'A8', 'candidateHeadRaw': u16(value, 1)}
        elif value[:1] == b'\xA1' and event['valueLength'] == 20:
            event['decoded'] = {'type': 'A1', **decode_status(value)}
            if event['missing']:
                event['decoded']['partial'] = True
        elif value[:1] in (b'\xA6', b'\xA9') and len(value) >= 2 and not event['missing']:
            event['decoded'] = {'type': f'{value[0]:02X}', 'result': value[1]}


def decode_att(meta, pdu, expected):
    if not pdu:
        raise ValueError(f"Missing ATT opcode at record {meta['record']}")
    opcode = pdu[0]
    event = dict(meta, opcode=f'{opcode:02X}', type=ATT_NAMES.get(opcode, 'Other'),
                 capturedPdu=pdu.hex().upper(), pduLength=expected, missing=expected - len(pdu))
    if len(pdu) < 3 or (opcode in (1, 4, 8, 16) and len(pdu) < 5):
        return event
    if opcode in (0x12, 0x52, 0x1B, 0x1D, 0x0A):
        event['handle'] = u16(pdu, 1)
        value = pdu[3:]
        event.update(valueLength=expected - 3, capturedValue=value.hex().upper())
    elif opcode == 1:
        event.update(requestOpcode=f'{pdu[1]:02X}', handle=u16(pdu, 2), error=pdu[4])
    elif opcode in (2, 3):
        event['mtu'] = u16(pdu, 1)
    elif opcode in (4, 8, 16):
        event.update(start=u16(pdu, 1), end=u16(pdu, 3))
    return event


def midstream_handle(entries):
    boundaries = set()
    candidates = set()
    for _, _, direction, _, packet in entries:
        if packet[:2] == b'\x04\x3e' and packet[3] in (1, 10) and packet[4] == 0:
            boundaries.add(u16(packet, 5))
        elif packet[:2] == b'\x04\x05' and packet[3] == 0:
            boundaries.add(u16(packet, 4))
        elif packet[0] == 2 and packet[7:9] == b'\x04\x00' and len(packet) >= 13:
            handle = u16(packet, 1) & 0xFFF
            if handle in boundaries or (packet[2] & 0x30) == 0x10:
                continue
            if not direction and packet[9] in (0x12, 0x52) and packet[10:16] == b'\x15\x00BLE,':
                candidates.add(handle)
            elif direction and packet[9:12] == b'\x1b\x12\x00' and (packet[12], u16(packet, 5)) in (
                    (0xA1, 23), (0xA8, 8)):
                candidates.add(handle)
    if len(candidates) > 1:
        raise ValueError(f'Ambiguous midstream BLE handles: {candidates}')
    return next(iter(candidates), None)


def sessions(entries, peer, initial_handle=None):
    active = {}
    result = []
    for number, micros, direction, original, packet in entries:
        meta = {'record': number, 'time': stamp(micros)}
        if packet[0] == 4:
            meta['hci'] = packet.hex().upper()
            if packet[1] == 0x3E and packet[3] in (1, 10) and packet[4] == 0:
                handle = u16(packet, 5)
                active.pop(handle, None)
                if address(packet[9:15]) != peer:
                    continue
                start = 27 if packet[3] == 10 else 15
                session = dict(meta, connectionHandle=handle, role=packet[7], addressType=packet[8],
                               **parameters(packet[start:]), updates=[], att=[], disconnect=None)
                active[handle] = session
                result.append(session)
            elif packet[1] == 5 and packet[3] == 0:
                session = active.pop(u16(packet, 4), None)
                if session:
                    session['disconnect'] = dict(meta, reason=packet[6])
            elif packet[1] == 0x3E and packet[3] == 3 and packet[4] == 0:
                session = active.get(u16(packet, 5))
                if session:
                    session['updates'].append(dict(meta, **parameters(packet[7:])))
            elif packet[1] == 12 and packet[3] == 0:
                session = active.get(u16(packet, 4))
                if session:
                    session['remoteVersion'] = dict(meta, version=packet[6], manufacturer=u16(packet, 7),
                                                    subversion=u16(packet, 9))
            continue
        if packet[0] != 2:
            continue
        flags = u16(packet, 1)
        handle = flags & 0xFFF
        if handle == initial_handle:
            session = dict(meta, connectionHandle=handle, midstream=True, updates=[], att=[], disconnect=None)
            active[handle] = session
            result.append(session)
            initial_handle = None
        session = active.get(handle)
        if not session:
            continue
        if flags >> 12 & 3 == 1 or u16(packet, 3) + 5 != original or u16(packet, 5) + 9 != original:
            raise ValueError(f'Fragmented or inconsistent ACL packet at #{number}')
        if u16(packet, 7) != 4:
            continue
        meta['direction'] = 'rx' if direction else 'tx'
        event = decode_att(meta, packet[9:], u16(packet, 5))
        session['att'].append(event)
    for session in result:
        events = session['att']
        session['counts'] = dict(Counter(event['type'] for event in events))
        session['mtu'] = min((event['mtu'] for event in events if 'mtu' in event),
                             default=None if session.get('midstream') else 23)
        table = session['gatt'] = gatt_table(events)
        services = {row['handle'] for row in table if row.get('uuid') == 'FFF1'}
        handles = {row['uuid']: row['handle'] for row in table
                   if row.get('service') in services and row.get('uuid') in ('FFF2', 'FFF3')}
        # Cached GATT and midstream captures may omit service discovery entirely.
        rx, tx = handles.get('FFF2', 0x12), handles.get('FFF3', 0x15)
        session['inferredHandles'] = sorted({'FFF2', 'FFF3'} - handles.keys())
        payloads = [event for event in events if event.get('handle') in (rx, tx)
                    and event['opcode'] in ('12', '52', '1B', '1D')]
        for event in payloads:
            decode_bed(event, bytes.fromhex(event['capturedValue']), rx, tx)
        session['payloads'] = dict(Counter('truncated' if item['missing'] else 'complete' for item in payloads))
        pending = None
        for event in events:
            if event['opcode'] == '12':
                pending = event
            elif pending and (event['opcode'] == '13' or event.get('requestOpcode') == '12'):
                pending['responseRecord'] = event['record']
                event['requestRecord'] = pending['record']
                pending = None
    return result


def gatt_table(events):
    attributes = {}
    ends = set()
    for event in events:
        pdu = bytes.fromhex(event['capturedPdu'])
        if len(pdu) < 2:
            continue
        if pdu[0] == 8 and len(pdu) >= 5:
            ends.add(u16(pdu, 3))
        if pdu[0] not in (5, 9, 17):
            continue
        size = (4 if pdu[1] == 1 else 18) if pdu[0] == 5 else pdu[1]
        if size < 4:
            continue
        for offset in range(2, len(pdu), size):
            item = pdu[offset:offset + size]
            if len(item) < 4:
                continue
            handle = u16(item)
            if pdu[0] == 9:
                if size not in (7, 21):
                    continue
                declaration = handle
                handle = item[3] if len(item) == 4 else u16(item, 3)
                if len(item) == 4 and handle not in attributes:
                    continue
                row = attributes.setdefault(handle, {'kind': 'characteristic', 'handle': handle})
                row.update(declaration=declaration, properties=f'{item[2]:02X}', propertiesRecord=event['record'])
                identifier = item[5:]
            elif pdu[0] == 17:
                row = attributes.setdefault(handle, {'kind': 'service', 'handle': handle})
                row.update(end=u16(item, 2))
                identifier = item[4:]
            else:
                row = attributes.setdefault(handle, {'kind': 'descriptor', 'handle': handle})
                identifier = item[2:]
            if len(item) == size:
                if 'uuid' in row and row['uuid'] != uuid(identifier):
                    raise ValueError(f'GATT conflict at handle {handle}')
                row.update(uuid=uuid(identifier), source='ATT', record=event['record'])
    service = characteristic = service_end = None
    for handle, row in sorted(attributes.items()):
        if service_end and handle > service_end:
            service = characteristic = service_end = None
        if row['kind'] == 'service':
            service = handle
            characteristic = None
            end = next((limit for limit in sorted(ends) if limit >= service), None)
            if end:
                row.setdefault('end', end)
            service_end = row.get('end')
        elif row['kind'] == 'characteristic':
            characteristic = handle
            row.update(service=service)
            if 'declaration' not in row and handle - 1 not in attributes:
                row.update(declaration=handle - 1, declarationInferred=True)
            row.setdefault('properties', None)
        else:
            row.update(service=service, characteristic=characteristic)
    return [attributes[handle] for handle in sorted(attributes)]


def analyze(data, *, name=None, peer=None):
    entries = list(records(data))
    reports = list(advertisements(entries))
    if name is not None:
        matches = {row['address'] for row in reports if row['name'] == name}
        if len(matches) != 1:
            raise ValueError('Expected one advertising address for this name. Try --address.')
        peer = matches.pop()
    if peer is not None:
        peer = peer.upper()
        if not re.fullmatch(r'(?:[A-F0-9]{2}:){5}[A-F0-9]{2}', peer):
            raise ValueError('Expected a colon-separated Bluetooth address')
    # Never attribute an anonymous session to a named or addressed peer.
    initial = midstream_handle(entries) if peer is None else None
    connections = sessions(entries, peer, initial)
    if not connections:
        raise ValueError('No matching session. Use --address or --name for a complete connection, '
                         'or omit both for an anonymous midstream capture.')
    return {'name': name, 'address': peer, 'sha256': hashlib.sha256(data).hexdigest(),
            'records': len(entries), 'start': stamp(entries[0][1]), 'end': stamp(entries[-1][1]),
            'controllerAdvertisingReports': [row for row in reports if row['address'] == peer],
            'sessions': connections}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('log', type=Path, help='H4 log or Android bugreport ZIP')
    target = parser.add_mutually_exclusive_group()
    target.add_argument('--name', help='Exact advertised local name')
    target.add_argument('--address', help='Connection address, e.g. 00:11:22:33:44:55')
    parser.add_argument('--output', type=Path, help='New private JSON file (default: print counts only)')
    parser.add_argument('--verify', action='store_true', help='Compare with existing --output without writing')
    args = parser.parse_args()
    if args.verify and not args.output:
        parser.error('--verify requires --output')
    try:
        result = analyze(read_capture(args.log), name=args.name, peer=args.address)
        if args.verify:
            if result != json.loads(args.output.read_text(encoding='utf-8')):
                parser.error('Parsed data does not match JSON')
            print('Verified')
        elif args.output:
            with args.output.open('x', encoding='utf-8') as stream:
                json.dump(result, stream, ensure_ascii=False, indent=2)
                stream.write('\n')
        for session in result['sessions']:
            print(session['time'], session['counts'], session['payloads'])
    except (OSError, ValueError, struct.error, IndexError) as error:
        parser.error(str(error))


if __name__ == '__main__':
    main()
