#!/usr/bin/python3
"""Innesto GNOME companion, including a private scrcpy runtime."""
import os, subprocess, hashlib, tarfile, tempfile, urllib.request, threading, sys
from pathlib import Path
import exchange
import gi
gi.require_version('Gtk','3.0')
from gi.repository import Gtk, GLib

RUNTIME='scrcpy-linux-x86_64-v5.2'
BIN=exchange.ROOT/RUNTIME
SHA='b5a13b73dd82d39dd2816b68e28c2f1ef8944d116b29b21b7f0ffd4cda174a9d'

def runtime():
    if not (BIN/'scrcpy').exists():
        with tempfile.TemporaryDirectory(dir=exchange.ROOT) as folder:
            archive=Path(folder)/'package.tar.gz'
            urllib.request.urlretrieve('https://github.com/Genymobile/scrcpy/releases/download/v5.2/'+RUNTIME+'.tar.gz',archive)
            if hashlib.sha256(archive.read_bytes()).hexdigest()!=SHA:
                raise ValueError('Firma del pacchetto non valida')
            with tarfile.open(archive) as tar:
                tar.extractall(folder,filter='data')
            (Path(folder)/RUNTIME).rename(BIN)

def backend():
    return exchange.ROOT/'innesto'

def install():
    entry=Path.home()/'.local/share/applications/innesto.desktop'
    entry.parent.mkdir(parents=True,exist_ok=True)
    import shlex
    shortcut=Path.home()/'.local/share/nautilus/scripts/Invia con Innesto'
    shortcut.parent.mkdir(parents=True,exist_ok=True)
    shortcut.write_text('#!/bin/sh\nexec /usr/bin/python3 '+shlex.quote(str(Path(__file__).resolve()))+' --send "$@"\n')
    shortcut.chmod(0o700)
    root=Path(__file__).resolve().parent
    bundled=root/'bin/innesto'
    if bundled.exists():
        binary=bundled
    else:
        client=root/'client'
        binary=client/'target/release/innesto'
        if not binary.exists() or any(f.stat().st_mtime>binary.stat().st_mtime for f in
                [*client.glob('src/*.rs'),client/'Cargo.toml',client.parent/'calls.py']):
            subprocess.run(['cargo','build','--release','--locked'],cwd=client,check=True)
    import shutil
    installed=exchange.ROOT/'innesto'
    staging=installed.with_suffix('.new')
    shutil.copy2(binary,staging)
    staging.replace(installed)
    installed.chmod(0o755)
    icon=exchange.ROOT/'innesto.svg'
    artwork=root/'assets/innesto.svg'
    shutil.copy2(artwork if artwork.exists() else root/'client/innesto.svg',icon)
    entry.write_text(f'[Desktop Entry]\nType=Application\nName=Innesto\nIcon={icon}\nExec={installed}\nStartupWMClass=innesto\nCategories=Utility;Network;\n')

def main():
    exchange.prepare()
    if sys.argv[1:2]==['--send']:
        try:
            for path in sys.argv[2:]:
                with open(path,'rb') as src:
                    exchange.put(exchange.OUTBOX,Path(path).name,src,os.fstat(src.fileno()).st_size)
            msg='Apri Scambio → Ricevi file sul telefono.'
        except Exception as error:
            msg=str(error)
        dialog=Gtk.MessageDialog(text='Innesto',secondary_text=msg,buttons=Gtk.ButtonsType.OK)
        dialog.run()
        dialog.destroy()
        return
    if '--install' in sys.argv:
        install()
        runtime()
        return
    app=Gtk.Application(application_id='it.brusegan.Innesto')
    GLib.set_prgname('innesto')
    GLib.set_application_name('Innesto')
    app.connect('activate',activate)
    app.run([])


def activate(app):
    if app.get_active_window():
        app.get_active_window().present()
        return
    from gi.repository import Gdk, Gio
    win=Gtk.ApplicationWindow(application=app,title='Innesto')
    win.set_default_size(710,540)
    win.set_icon_from_file(str(Path(__file__).parent/'client/innesto.svg'))
    layout=Gtk.Box(orientation=Gtk.Orientation.VERTICAL,spacing=16,border_width=20)
    win.add(layout)
    stack=Gtk.Stack(transition_type=Gtk.StackTransitionType.CROSSFADE)
    switch=Gtk.StackSwitcher(stack=stack,halign=Gtk.Align.CENTER)
    layout.pack_start(switch,False,False,0)
    layout.pack_start(stack,True,True,0)
    status=Gtk.Label(label='Pronto',wrap=True,xalign=0,selectable=True)
    layout.pack_end(status,False,False,0)
    layout.pack_end(Gtk.Separator(),False,False,0)
    def task(job):
        def work():
            try:
                msg=job()
            except Exception as err:
                msg=str(err)
            GLib.idle_add(status.set_text,msg[:300] or 'Operazione completata')
        status.set_text('Operazione in corso…')
        threading.Thread(target=work,daemon=True).start()
    def command(key):
        result=subprocess.run([backend(),'--action='+key],text=True,capture_output=True)
        return (result.stderr if result.returncode else result.stdout).strip()
    def page(name,heading,description):
        scroll=Gtk.ScrolledWindow(hscrollbar_policy=Gtk.PolicyType.NEVER)
        stack.add_titled(scroll,name,name)
        box=Gtk.Box(orientation=Gtk.Orientation.VERTICAL,spacing=10,border_width=8)
        scroll.add(box)
        title=Gtk.Label(xalign=0)
        title.set_markup('<big><b>'+heading+'</b></big>')
        box.pack_start(title,False,False,0)
        box.pack_start(Gtk.Label(label=description,wrap=True,xalign=0),False,False,0)
        grid=Gtk.Grid(column_homogeneous=True,column_spacing=12,row_spacing=10)
        box.pack_start(grid,False,False,8)
        return box,grid
    def button(grid,label,icon,fn):
        i=len(grid.get_children())
        b=Gtk.Button()
        row=Gtk.Box(spacing=10,border_width=9)
        row.pack_start(Gtk.Image.new_from_icon_name(icon,Gtk.IconSize.BUTTON),False,False,0)
        row.pack_start(Gtk.Label(label=label,wrap=True,xalign=0),True,True,0)
        b.add(row)
        b.get_accessible().set_name(label)
        b.connect('clicked',lambda _:fn())
        grid.attach(b,i%2,i//2,1,1)
        return b
    def actions(grid,items):
        for label,icon,key in items:
            button(grid,label,icon,lambda k=key:task(lambda:command(k)))
    def queue(paths):
        for path in paths:
            with open(path,'rb') as src:
                exchange.put(exchange.OUTBOX,Path(path).name,src,os.fstat(src.fileno()).st_size)
        return f'{len(paths)} file disponibili. Sul telefono scegli Scambio → Ricevi file dal PC.'
    def send():
        picker=Gtk.FileChooserNative.new('Scegli i file per il telefono',win,Gtk.FileChooserAction.OPEN,'Aggiungi','Annulla')
        picker.set_select_multiple(True)
        if picker.run()==Gtk.ResponseType.ACCEPT:
            paths=picker.get_filenames()
            task(lambda:queue(paths))
        picker.destroy()
    def dropped(_,context,x,y,data,info,when):
        paths=[Gio.File.new_for_uri(uri).get_path() for uri in data.get_uris()]
        valid=bool(paths) and all(paths)
        if valid:
            task(lambda:queue(paths))
        Gtk.drag_finish(context,valid,False,when)
    win.drag_dest_set(Gtk.DestDefaults.ALL,[],Gdk.DragAction.COPY)
    win.drag_dest_add_uri_targets()
    win.connect('drag-data-received',dropped)
    box,grid=page('File','Scambia file con il telefono',
        'Trascina qui i file oppure sceglili dal computer. Sul telefono apri Scambio e tocca «Ricevi file dal PC».')
    button(grid,'Scegli file per il telefono','document-send-symbolic',send).get_style_context().add_class('suggested-action')
    actions(grid,[('Apri i file ricevuti','folder-download-symbolic','Ricevuti'),
        ('Vedi i file in attesa','folder-symbolic','Da inviare'),
        ('Scatta una foto col telefono','camera-photo-symbolic','photo'),
        ('Scansiona un documento in PDF','scanner-symbolic','scan')])
    def pair():
        path=subprocess.check_output([sys.executable,Path(__file__).with_name('access.py'),'pair'],text=True,timeout=8).strip()
        subprocess.Popen(['xdg-open',Path(path).parent])
        return f'Trasferisci {Path(path).name} in privato. Sul telefono scegli Associa un PC. Il file dà pieno accesso al PC, elimina le copie dopo l’importazione.'
    button(grid,'Associa un telefono','list-add-symbolic',lambda:task(pair))
    box.pack_start(Gtk.Label(label='Foto e scansioni avviate dal PC richiedono il debug Android autorizzato.',xalign=0,wrap=True),False,False,0)
    box,grid=page('Telefono','Controlla Android dal computer',
        'Collega il telefono via USB o con il debug wireless e autorizza questo computer sul telefono.')
    actions(grid,[('Mostra lo schermo del telefono','phone-symbolic','mirror'),
        ('Controlla a schermo spento','display-brightness-symbolic','dark'),
        ('Fai squillare il telefono','audio-volume-high-symbolic','ring'),
        ('Apri le notifiche','preferences-system-notifications-symbolic','alerts'),
        ('Apri i messaggi','mail-unread-symbolic','sms'),
        ('Gestisci l’hotspot del telefono','network-wireless-symbolic','hotspot'),
        ('Verifica il collegamento','view-refresh-symbolic','model')])
    flag=exchange.ROOT/'auto-hotspot'
    auto=Gtk.CheckButton(label='Richiedi l’hotspot via USB dopo 30 secondi senza rete')
    auto.set_active(flag.exists())
    def toggle(b):
        if b.get_active():
            flag.write_text('enabled')
            status.set_text('Abilita anche l’hotspot automatico in Innesto sul telefono.')
        else:
            flag.unlink(missing_ok=True)
    auto.connect('toggled',toggle)
    box.pack_start(auto,False,False,0)
    box,grid=page('Appunti','Copia testo tra telefono e computer',
        'Con il debug autorizzato, il nuovo testo copiato viene condiviso per 15 minuti. Può includere password e codici.')
    session=None
    def clipboard():
        nonlocal session
        if session:
            session.stdin.close()
            return
        session=subprocess.Popen([backend(),'--clipboard'],stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True)
        clip.set_label('Interrompi la condivisione')
        def check():
            nonlocal session
            if session.poll() is None:
                return True
            status.set_text(session.stdout.read().strip() or 'Condivisione terminata')
            session=None
            clip.set_label('Condividi per 15 minuti')
            return False
        GLib.timeout_add(500,check)
    clip=Gtk.Button(label='Condividi per 15 minuti')
    clip.connect('clicked',lambda _:clipboard())
    box.pack_start(clip,False,False,0)
    box,grid=page('Chiamate','Usa il PC come vivavoce',
        'Associa il telefono via Bluetooth e scegli il computer come uscita durante la chiamata. Per aprire le schermate Android dal PC serve il debug autorizzato.')
    actions(grid,[('Apri Bluetooth sul telefono','bluetooth-symbolic','bluetooth'),
        ('Apri il tastierino del telefono','call-start-symbolic','dial'),
        ('Usa microfono e casse del PC','audio-input-microphone-symbolic','hfp'),
        ('Disattiva il vivavoce del PC','media-playback-stop-symbolic','stop-hfp')])
    monitor=subprocess.Popen([backend(),'--monitor'])
    def shutdown(_):
        monitor.terminate()
        if session and not session.stdin.closed:
            session.stdin.close()
    win.connect('destroy',shutdown)
    win.show_all()

if __name__=='__main__':
    main()
