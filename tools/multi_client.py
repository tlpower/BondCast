"""Two independent AirPlay clients on the dedicated Android emulator."""
import plistlib
import re
import socket
import subprocess
import sys

serial = sys.argv[1]
assert re.fullmatch(r'emulator-\d+', serial)
def adb(*args):
    return subprocess.check_output(['adb', '-s', serial, *args], timeout=12).decode().strip()

def request(channel, command, seq, payload=b'', expected=200):
    header = (f'{command} RTSP/1.0\r\nCSeq: {seq}\r\nUser-Agent: AirPlay/550.10\r\n'
              f'Content-Length: {len(payload)}\r\n\r\n')
    channel.sendall(header.encode() + payload)
    with channel.makefile('rb') as response:
        status = response.readline().decode().strip()
        print(command, status)
        assert status.startswith(f'RTSP/1.0 {expected} '), status
        length = 0
        while True:
            line = response.readline()
            if line == b'\r\n':
                break
            assert line
            if line.lower().startswith(b'content-length:'):
                length = int(line.split(b':')[1])
        return response.read(length)

port = re.findall(r'Mirror listening on (\d+)', adb('logcat','-d','-s','BondCast.Native'))[-1]
local = adb('forward','tcp:0','tcp:' + port)
try:
    def client():
        return socket.create_connection(('127.0.0.1', int(local)), 4)
    with client() as first, client() as second:
        info = plistlib.loads(request(first, 'GET /info', 1))
        print('Receiver', info['name'])
        if len(sys.argv) > 2:
            assert info['name'] == sys.argv[2]
        assert info == plistlib.loads(request(second, 'GET /info', 1))
        request(second, 'OPTIONS *', 2)
        assert request(second, 'POST /pair-setup', 3, bytes(32)) == info['pk']
        request(first, 'OPTIONS *', 2)
        with client() as retry:
            assert request(retry, 'POST /pair-setup', 1, bytes(32)) == info['pk']
        # Exercise admission without starting audio/video on the emulator.
        setup = plistlib.dumps({'streams': []}, fmt=plistlib.FMT_BINARY)
        teardown = plistlib.dumps({}, fmt=plistlib.FMT_BINARY)
        request(second, 'SETUP rtsp://localhost/2', 4, setup)
        request(first, 'SETUP rtsp://localhost/1', 3, setup, expected=409)
        request(second, 'TEARDOWN rtsp://localhost/2', 5, teardown)
        assert second.recv(1) == b''
        request(first, 'SETUP rtsp://localhost/1', 4, setup)
        request(first, 'TEARDOWN rtsp://localhost/1', 5, teardown)
        assert first.recv(1) == b''
        print('Parallel discovery, pair-setup, exclusivity, handover OK on', port)
finally:
    adb('forward','--remove','tcp:' + local)
