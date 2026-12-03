"""Measure the 16 KB page alignment of every native library an APK carries.

The store's rule has two halves, and both are properties of the archive rather than of the build that
made it. Each `.so` entry must sit on a 16 KB boundary in the archive and must not be compressed - a
compressed entry is unpacked to a temporary file, where alignment is whatever the unpacking produces.
And inside each `.so`, every `PT_LOAD` segment must declare `p_align` of at least 0x4000: that is the
number the kernel reads when it maps the library, and a library that declares 0x1000 is mapped in
pages of four kilobytes, which a 16 KB kernel cannot do.

    python android/scripts/elfalign.py <apk>

Prints one line per `.so` - the declared `p_align`, the offset its bytes begin at, whether that offset
is on a 16 KB boundary, and whether it is stored uncompressed - and a verdict naming the entries that
are not aligned. The alignment a Chaquopy release ships with is set by that release, so the number
this prints is a fact about the version named in `gradle/libs.versions.toml`.
"""
import struct
import sys
import zipfile

PAGE = 0x4000


def aligns(data: bytes):
    """(class, the largest p_align over the PT_LOAD segments) of an ELF image, None when not ELF."""
    if len(data) < 64 or data[:4] != b"\x7fELF":
        return None
    elfclass = data[4]                                   # 1 = 32-bit, 2 = 64-bit
    code = "<" if data[5] == 1 else ">"                  # 1 = little-endian
    if elfclass == 2:
        e_phoff = struct.unpack(code + "Q", data[32:40])[0]
        e_phentsize = struct.unpack(code + "H", data[54:56])[0]
        e_phnum = struct.unpack(code + "H", data[56:58])[0]
    else:
        e_phoff = struct.unpack(code + "I", data[28:32])[0]
        e_phentsize = struct.unpack(code + "H", data[42:44])[0]
        e_phnum = struct.unpack(code + "H", data[44:46])[0]
    widest = 0
    for i in range(e_phnum):
        off = e_phoff + i * e_phentsize
        ph = data[off:off + e_phentsize]
        if len(ph) < (56 if elfclass == 2 else 32):
            break                                        # the table runs past the file
        if struct.unpack(code + "I", ph[0:4])[0] != 1:
            continue                                     # not a PT_LOAD
        align_at = 48 if elfclass == 2 else 28
        widest = max(widest, struct.unpack(code + ("Q" if elfclass == 2 else "I"),
                                           ph[align_at:align_at + (8 if elfclass == 2 else 4)])[0])
    return elfclass, widest


def data_start(raw, entry) -> int:
    """Where an entry's bytes begin in the archive.

    The local header's own name and extra lengths decide it. The central directory carries its own,
    longer extra field, and zipalign puts its padding in the local header - reading the central
    lengths makes an aligned entry look unaligned by exactly that padding.
    """
    raw.seek(entry.header_offset)
    head = raw.read(30)
    if head[:4] != b"\x50\x4b\x03\x04":
        raise ValueError("no local header at %d" % entry.header_offset)
    name_len, extra_len = struct.unpack("<HH", head[26:30])
    return entry.header_offset + 30 + name_len + extra_len


def main(apk_path: str, page: int = PAGE):
    not_aligned = []
    with zipfile.ZipFile(apk_path) as apk, open(apk_path, "rb") as raw:
        entries = [i for i in apk.infolist() if i.filename.endswith(".so")]
        print("%d .so entries in %s" % (len(entries), apk_path))
        for entry in entries:
            got = aligns(apk.read(entry))
            if got is None:
                print("  %-70s not an ELF image" % entry.filename)
                not_aligned.append(entry.filename)
                continue
            _, p_align = got
            start = data_start(raw, entry)
            on_boundary = start % page == 0
            stored = entry.compress_type == 0
            ok = p_align >= page and on_boundary and stored
            if not ok:
                not_aligned.append(entry.filename)
            print("  %-70s p_align=0x%-6x data@0x%-9x %-8s stored=%-5s %s"
                  % (entry.filename, p_align, start,
                     "aligned" if on_boundary else "OFF-ALIGNED", stored,
                     "ok" if ok else "NOT 16 KB"))
    print("VERDICT: %s" % ("all %d .so are 16 KB aligned" % len(entries) if not not_aligned
                           else "%d of %d .so are NOT 16 KB aligned" % (len(not_aligned), len(entries))))
    for name in not_aligned:
        print("   not aligned:", name)
    return 0 if not not_aligned else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
