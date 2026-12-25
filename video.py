"""HTTPS camera receiver. Pipe stdout to FFmpeg, or run with --view."""
import pathlib,ssl,sys,time,urllib.request,subprocess
folder=pathlib.Path.home()/'.config/innesto'
host=(folder/'network').read_text().split('INNESTO_IP=')[1].splitlines()[0]
ctx=ssl.create_default_context(cafile=str(folder/'cert.pem'))
req=urllib.request.Request('https://'+host+':8743/camera',headers={
    'Authorization':'Bearer '+(folder/'token').read_text().strip()})
viewer=None
if '--view' in sys.argv:
    viewer=subprocess.Popen(['ffplay','-window_title','Innesto Camera','-fflags','nobuffer',
        '-flags','low_delay','-f','mjpeg','-framerate','8','-i','pipe:0'],stdin=subprocess.PIPE)
out=viewer.stdin if viewer else sys.stdout.buffer
while not viewer or viewer.poll() is None:
    try:
        with urllib.request.urlopen(req,context=ctx,timeout=4) as response:
            out.write(response.read())
            out.flush()
    except urllib.error.HTTPError as error:
        if error.code!=404:
            raise
        time.sleep(.5)
    time.sleep(.125)
