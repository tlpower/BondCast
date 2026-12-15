"""Check local unicast responses from services on the dedicated emulator."""
import re, subprocess, sys
serial=sys.argv[1]
assert re.fullmatch(r'emulator-\d+', serial)
def query(message,ip,port):
    return subprocess.run(['adb','-s',serial,'shell','toybox','nc','-u','-q','1','-W','2',ip,str(port)],input=message,stdout=subprocess.PIPE,timeout=7).stdout
logs=subprocess.check_output(['adb','-s',serial,'logcat','-d','-s','BondCast']).decode()
ip=re.findall(r'Renderer http://([\d.]+):',logs)[-1]
ssdp = b'M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: "ssdp:discover"\r\nMX: 1\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n'
response=query(ssdp,ip,1900)
print('SSDP',response[:160])
assert b'/device.xml' in response
for name in (b'_airplay',b'_raop'):
    packet=bytes.fromhex('123400000001000000000000') + bytes([len(name)]) + name + b'\x04_tcp\x05local\0\x00\x0c\x80\x01'
    result=query(packet,ip,5353)
    print('mDNS',name,len(result),'BondCast' if b'BondCast' in result else 'no reply')
    assert b"BondCast" in result
    # Both TXT records must advertise mirroring without receiver-side rotation.
    key = b'features' if name == b'_airplay' else b'ft'
    flags = re.search(key + rb'=(0x[0-9a-fA-F]+),', result)
    assert flags and int(flags[1], 16) & 0x180 == 0x80, (name, flags)
