"""Route the active Bluetooth hands-free gateway to the PC, with explicit start/stop."""
import json
import subprocess
import sys

def pactl(*args):
    return subprocess.check_output(['pactl',*args],text=True,timeout=5).strip()

def items(kind):
    return json.loads(pactl('-f','json','list',kind))

def native(phone):
    address=phone['name'].removeprefix('bluez_card.')
    streams=[]
    for kind,prefix in [('sink-input','bluez_input.'),('source-output','bluez_output.')]:
        for node in items(kind+'s'):
            if node.get('properties',{}).get('node.name','').startswith(prefix+address+'.'):
                streams.append((kind,str(node['index'])))
    return streams

def stop():
    for card in items('cards'):
        if card.get('active_profile')=='audio-gateway':
            for kind,index in native(card):
                pactl('set-'+kind+'-mute',index,'1')
    unload()

def unload():
    for line in pactl('list','modules','short').splitlines():
        fields=line.split('\t')
        if len(fields)>=3 and fields[1]=='module-loopback' and 'sink_input_properties=media.name=InnestoCall' in fields[2].split():
            pactl('unload-module',fields[0])

def start():
    phones=[c for c in items('cards') if c['name'].startswith('bluez_card.') and
            c['active_profile'] in ('audio-gateway','headset-audio-gateway','handsfree-audio-gateway','hfp_ag','hfp-ag')]
    if len(phones)!=1:
        raise ValueError('Associa il telefono via Bluetooth e seleziona il PC come vivavoce durante la chiamata.')
    if phones[0]['active_profile']=='audio-gateway':
        streams=native(phones[0])
        if len(streams)!=2:
            raise ValueError('Telefono associato. Avvia la chiamata e seleziona il PC come vivavoce.')
        for kind,index in streams:
            pactl('set-'+kind+'-mute',index,'0')
        return
    phone=phones[0]['index']
    def endpoint(kind):
        matches=[n['name'] for n in items(kind) if (str(n.get('card'))==str(phone) or n.get('properties',{}).get('device.name')==phones[0]['name']) and not n['name'].endswith('.monitor')]
        if len(matches)!=1:
            raise ValueError('Audio telefonico non disponibile. Controlla il profilo vivavoce.')
        return matches[0]
    incoming,outgoing=endpoint('sources'),endpoint('sinks')
    speaker,mic=pactl('get-default-sink'),pactl('get-default-source')
    if speaker==outgoing or mic==incoming or mic.endswith('.monitor'):
        raise ValueError('Seleziona prima le cuffie e il microfono locali nelle impostazioni audio.')
    unload()
    try:
        for src,dst in [(incoming,speaker),(mic,outgoing)]:
            pactl('load-module','module-loopback','source='+src,'sink='+dst,'latency_msec=45',
                  'source_dont_move=true','sink_dont_move=true','sink_input_properties=media.name=InnestoCall')
    except Exception:
        stop()
        raise

if __name__=='__main__':
    try:
        if sys.argv[1]=='hfp':
            start()
            print('Vivavoce attivo. Al termine premi Ferma audio.')
        else:
            stop()
            print('Vivavoce disattivato')
    except Exception as error:
        sys.exit(str(error))
