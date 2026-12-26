"""Real D3D11 shared-texture round-trip and native lifecycle checks."""
import ctypes as C
import os
import pathlib
import struct
import subprocess
import threading
import time

root = pathlib.Path(__file__).resolve().parents[3]
dll = C.CDLL(str(root / 'build/native-check/Release/spw-spout.dll'))
dll.spw_spout_create.argtypes = [C.c_char_p, C.c_int]
dll.spw_spout_create.restype = C.c_void_p
dll.spw_spout_send.argtypes = [C.c_void_p, C.c_void_p, C.c_int, C.c_int]
dll.spw_spout_send_band.argtypes = [*dll.spw_spout_send.argtypes, C.c_int]
dll.spw_spout_destroy.argtypes = [C.c_void_p]
dll.spw_spout_error.restype = C.c_char_p
probe = root / 'build/native-check/Release/spout-probe.exe'
out = root / 'build/verification'
out.mkdir(parents=True, exist_ok=True)
name = f'SPW Native Check {os.getpid()}'
assert not dll.spw_spout_create(b'SPW Invalid Adapter Check', 31)
assert dll.spw_spout_error()


def roundtrip(w, h, data, path, send):
    pixels = (C.c_ubyte * len(data)).from_buffer(data)
    assert send(pixels) == 1, dll.spw_spout_error()
    with subprocess.Popen([str(probe), name, str(path)], stdout=subprocess.PIPE) as receiver:
        deadline = time.monotonic() + 20
        while receiver.poll() is None and time.monotonic() < deadline:
            assert send(pixels) in (1, 2), dll.spw_spout_error()
            time.sleep(.016)
        assert receiver.wait(timeout=2) == 0
    raw = path.read_bytes()
    assert struct.unpack('<II', raw[:8]) == (w, h)
    assert raw[8:] == data, 'Shared texture changed BGRA, alpha or orientation'


for cycle, (w, h) in enumerate([(320, 128), (640, 256), (320, 128)]):
    sender = dll.spw_spout_create(name.encode(), 0)
    assert sender, dll.spw_spout_error()
    # Red at top, blue at bottom; RGB <= alpha. Transparent right half.
    data = bytearray(w * h * 4)
    for y in range(h):
        for x in range(w // 2):
            p = (y * w + x) * 4
            data[p:p+4] = bytes([0, 0, 128, 128] if y < h // 2 else [192, 0, 0, 192])
    roundtrip(w, h, data, out / f'native-{cycle}.bgra',
              lambda pixels: dll.spw_spout_send(sender, pixels, w, h))
    dll.spw_spout_destroy(sender)
    senders = subprocess.check_output([str(probe)]).decode(errors='replace')
    assert name not in senders.splitlines(), 'Sender leaked after destroy'
    print(f'PASS roundtrip/lifecycle {w}x{h}', flush=True)
print('PASS invalid adapter; exact BGRA/alpha/orientation; repeat create/destroy and resize')

# Keep the same handle through shrink, expansion, full-frame fallback and texture reallocation.
def check_busy(sender):
    # Hold this test sender's texture on a distinct thread, as a slow receiver would.
    kernel = C.WinDLL('kernel32', use_last_error=True)
    kernel.OpenMutexW.argtypes = [C.c_uint32, C.c_int, C.c_wchar_p]
    kernel.OpenMutexW.restype = C.c_void_p
    kernel.WaitForSingleObject.argtypes = [C.c_void_p, C.c_uint32]
    kernel.ReleaseMutex.argtypes = kernel.CloseHandle.argtypes = [C.c_void_p]
    ready, done = threading.Event(), threading.Event()

    def hold():
        mutex = kernel.OpenMutexW(0x100001, 0, name + '_SpoutAccessMutex')
        assert mutex
        try:
            assert kernel.WaitForSingleObject(mutex, 1000) == 0
            ready.set()
            done.wait(3)
            assert kernel.ReleaseMutex(mutex)
        finally:
            kernel.CloseHandle(mutex)

    blocker = threading.Thread(target=hold)
    blocker.start()
    try:
        assert ready.wait(2)
        blank = C.create_string_buffer(640 * 256 * 4)
        assert dll.spw_spout_send_band(sender, blank, 640, 256, 119) == 2
    finally:
        done.set()
        blocker.join()


sender = dll.spw_spout_create(name.encode(), 0)
assert sender, dll.spw_spout_error()
try:
    blank = C.create_string_buffer(320 * 128 * 4)
    for padding in (-1, 64, 2**31 - 1):
        assert dll.spw_spout_send_band(sender, blank, 320, 128, padding) == 0
    for index, (w, h, padding) in enumerate([
        (640, 256, 16), (640, 256, 99), (640, 256, 45), (640, 256, 0),
        (640, 256, 110), (321, 129, 64), (1280, 512, 184), (1280, 512, 236),
        (3840, 2160, 864), (3840, 2160, 1040), (320, 128, 12),
    ]):
        data = bytearray(w * h * 4)
        for y in range(padding, h - padding):
            data[y*w*4:(y+1)*w*4] = bytes([y % 128, 20 + index, 127, 160]) * w
        roundtrip(w, h, data, out / f'band-{index}.bgra',
                  lambda pixels: dll.spw_spout_send_band(sender, pixels, w, h, padding))
        if index == 0:
            check_busy(sender)
finally:
    dll.spw_spout_destroy(sender)
print('PASS transparent margins, busy receiver, resize through 4K and stale pixels after shrinking')
