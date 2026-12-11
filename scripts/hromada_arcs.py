"""Hromada outlines as shared borders: the packing that apps/alerts/src/main/assets/hromadas.bin uses.

Two neighbouring hromadas share every point of their common border, so each border is stored once as an arc and every
ring lists the arcs it is made of (an arc walked backwards is ~index). Points are zigzag varint deltas, chained across
arcs. The outlines are exactly the ones mapshaper produced; only the bytes change.

Layout: "HRM2", varint arcs, per arc (varint points, per point varint dx, varint dy), varint hromadas, per hromada
(u16 name length, UTF-8 name, varint rings, per ring (varint arcs, per arc zigzag varint reference)).
"""
import struct


def zigzag(value):
    return value * 2 if value >= 0 else -value * 2 - 1


def unzigzag(value):
    return value // 2 if value % 2 == 0 else -(value + 1) // 2


def varint(out, value):
    while True:
        byte = value & 0x7F
        value >>= 7
        if value:
            out.append(byte | 0x80)
        else:
            out.append(byte)
            return


def junctions(rings):
    """Points where a border starts or ends: visited twice with different neighbours (TopoJSON's rule)."""
    seen, result = {}, set()
    for ring in rings:
        n = len(ring)
        for i, point in enumerate(ring):
            pair = frozenset((ring[i - 1], ring[(i + 1) % n]))
            known = seen.setdefault(point, pair)
            if known != pair:
                result.add(point)
    return result


def pack(features):
    """features: [(name, [ring as [(x, y), ...] without the closing repeat])] -> bytes."""
    rings = [ring for _, polygon in features for ring in polygon]
    cut = junctions(rings)
    for ring in rings:
        if not any(p in cut for p in ring):
            cut.add(min(ring))  # a ring that touches no other ring starts at its smallest point, on both sides alike
    arcs, index = [], {}
    body = []
    for name, polygon in features:
        refs_of_rings = []
        for ring in polygon:
            start = next(i for i, p in enumerate(ring) if p in cut)
            walk = ring[start:] + ring[:start] + [ring[start]]
            refs, piece = [], [walk[0]]
            for point in walk[1:]:
                piece.append(point)
                if point in cut:
                    key = tuple(piece)
                    if key in index:
                        refs.append(index[key])
                    elif key[::-1] in index:
                        refs.append(~index[key[::-1]])
                    else:
                        index[key] = len(arcs)
                        arcs.append(key)
                        refs.append(index[key])
                    piece = [point]
            refs_of_rings.append(refs)
        body.append((name, refs_of_rings))
    out = bytearray(b"HRM2")
    varint(out, len(arcs))
    px = py = 0
    for arc in arcs:
        varint(out, len(arc))
        for x, y in arc:
            varint(out, zigzag(x - px))
            varint(out, zigzag(y - py))
            px, py = x, y
    varint(out, len(body))
    for name, refs_of_rings in body:
        encoded = name.encode()
        out += struct.pack(">H", len(encoded)) + encoded
        varint(out, len(refs_of_rings))
        for refs in refs_of_rings:
            varint(out, len(refs))
            for ref in refs:
                varint(out, zigzag(ref))
    return bytes(out)


def unpack(data):
    """bytes -> [(name, [ring without the closing repeat])], the way the app reads it."""
    assert data[:4] == b"HRM2"
    pos = 4

    def read():
        nonlocal pos
        value = shift = 0
        while True:
            byte = data[pos]
            pos += 1
            value |= (byte & 0x7F) << shift
            shift += 7
            if byte < 0x80:
                return value
    arcs, px, py = [], 0, 0
    for _ in range(read()):
        arc = []
        for _ in range(read()):
            px += unzigzag(read())
            py += unzigzag(read())
            arc.append((px, py))
        arcs.append(arc)
    features = []
    for _ in range(read()):
        size = struct.unpack_from(">H", data, pos)[0]
        name = data[pos + 2:pos + 2 + size].decode()
        pos += 2 + size
        polygon = []
        for _ in range(read()):
            ring = []
            for _ in range(read()):
                ref = unzigzag(read())
                arc = arcs[ref] if ref >= 0 else arcs[~ref][::-1]
                ring.extend(arc if not ring else arc[1:])
            polygon.append(ring[:-1])
        features.append((name, polygon))
    return features
