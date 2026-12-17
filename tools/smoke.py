"""Run against a dedicated local Android emulator with BondCast open."""
import os, plistlib, re, subprocess, sys, threading, time
from pathlib import Path
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import xml.etree.ElementTree as ET

serial, movie = sys.argv[1:]
assert re.fullmatch(r'emulator-\d+', serial)
out = Path('.build')
def adb(*args, data=None):
    return subprocess.run(['adb','-s',serial,*args],input=data,stdout=subprocess.PIPE,check=True,timeout=15).stdout

class Clip(SimpleHTTPRequestHandler):
    def do_GET(self):
        if self.path != '/test.mp4':
            return self.send_error(404)
        self.send_response(200)
        self.send_header('Content-Type','video/mp4')
        self.send_header('Content-Length',str(os.stat(movie).st_size))
        self.end_headers()
        try:
            with open(movie,'rb') as f: self.copyfile(f,self.wfile)
        except (ConnectionError, BrokenPipeError): pass
    def do_HEAD(self):
        self.send_error(405)

logs = adb('logcat','-d','-s','BondCast','BondCast.Native').decode()
ip, port = re.findall(r'Renderer http://([\d.]+):(\d+)/device.xml',logs)[-1]
air = re.findall(r'Mirror listening on (\d+)',logs)[-1]
def request(host,port,req):
    data = adb('shell','toybox','nc','-w','3','-q','1',host,port,data=req)
    assert b'200 OK' in data[:30],data[:500]
    return data.split(b'\r\n\r\n',1)[1]

v=plistlib.loads(request('127.0.0.1',air,b'GET /info RTSP/1.0\r\nCSeq: 1\r\nUser-Agent: AirPlay/550.10\r\n\r\n'))
display=v['displays'][0]
assert v['name']=='BondCast' and [display[k] for k in ('width','height','maxFPS')]==[2560,1440,60]
assert v['features'] & (1 << 42) and abs(display['refreshRate'] - 1/60) < 1e-6
assert display['rotation'] is False and v['features'] & (1 << 8) == 0
assert v['features'] & 0xb3 == 0x80  # mirror; no photo, slideshow, video, HLS
print('Mirror /info 1440p60 + HEVC + sender-side rotation OK')
dev = request(ip,port,b'GET /device.xml HTTP/1.1\r\nHost: TV\r\n\r\n')
assert ET.fromstring(dev).find('.//{*}friendlyName').text=='BondCast'
class LocalServer(ThreadingHTTPServer):
    def server_bind(self):
        import socketserver
        socketserver.TCPServer.server_bind(self)
        self.server_name='localhost'
        self.server_port=self.server_address[1]
server=LocalServer(('127.0.0.1',0),Clip)
threading.Thread(target=server.serve_forever,daemon=True).start()
def soap(action,**params):
    ns='urn:schemas-upnp-org:service:AVTransport:1'
    args=''.join(f'<{k}>{v}</{k}>' for k,v in params.items())
    body=(f'<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:{action} xmlns:u="{ns}"><InstanceID>0</InstanceID>{args}</u:{action}></s:Body></s:Envelope>').encode()
    headers=f'POST /control/AVTransport HTTP/1.1\r\nHost: TV\r\nSOAPAction: "{ns}#{action}"\r\nContent-Length: {len(body)}\r\n\r\n'.encode()
    result = ET.fromstring(request(ip,port,headers+body))
    print(action,[n.text for n in result.iter() if n.text])
    return result

soap('SetAVTransportURI',CurrentURI=f'http://10.0.2.2:{server.server_port}/test.mp4',CurrentURIMetaData='')
soap('Play',Speed=1)
time.sleep(3)
(out/'play.png').write_bytes(adb('exec-out','screencap','-p'))
assert soap('GetTransportInfo').find('.//CurrentTransportState').text=='PLAYING'
assert soap('GetPositionInfo').find('.//RelTime').text!='00:00:00'
adb('shell','input','keyevent','23')
assert soap('GetTransportInfo').find('.//CurrentTransportState').text=='PAUSED_PLAYBACK'
soap('Seek',Unit='REL_TIME',Target='00:00:10')
assert soap('GetPositionInfo').find('.//RelTime').text=='00:00:10'
soap('Play',Speed=1)
time.sleep(1)
adb('shell','input','keyevent','4')
assert soap('GetTransportInfo').find('.//CurrentTransportState').text=='NO_MEDIA_PRESENT'
server.shutdown()
print('Smoke OK')
