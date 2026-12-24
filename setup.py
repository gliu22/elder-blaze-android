#!/usr/bin/env python3
"""Make the game's pictures, sounds, data and text from your own copy of Elder Blaze.

    python3 setup.py

Before running it, put the installed game's folder (E_Blaze1.exe, GRP, BGM, SE) in

    original/zh    the Traditional Chinese version (needed)
    original/ja    the Japanese version (optional: without it the Japanese language has no proper text)

Nothing in original/ is changed. What it makes goes to assets/, generated/, work/ and android/res/, none of
which belong in the repository. Then run ./build.sh.
"""
import hashlib, os, re, shutil, subprocess, sys

ROOT = os.path.dirname(os.path.abspath(__file__))
TOOLS = os.path.join(ROOT, 'tools')
WORK = os.path.join(ROOT, 'work')
IMG = os.path.join(ROOT, 'assets', 'img')
LANG = os.path.join('local', 'elderblaze', 'core', 'Lang.java')
# the two programs the text markers were made from
EXE = {'z': ('zh', 'cp950', 'a6cff60275039ac5905becf581e4e4726aba04636de1eff27ec852723cbe1002'),
       'j': ('ja', 'cp932', '058ce0497bc8df7d0eb01013ef1da4ee3bab9e63b8c47bed4f65769bb2ef4c8e')}
MARK = re.compile(r'@\{([zj])([0-9a-f]+),(\d+)\}')


def find(folder, name):
    """A file or folder by name, whatever the case of its letters."""
    for n in os.listdir(folder) if os.path.isdir(folder) else ():
        if n.lower() == name.lower():
            return os.path.join(folder, n)
    return None


def programs():
    found = {}
    for key, (folder, _, digest) in EXE.items():
        path = find(os.path.join(ROOT, 'original', folder), 'E_Blaze1.exe')
        if path is None:
            if key == 'z':
                sys.exit('E_Blaze1.exe not found in original/zh.\n' + __doc__)
            print('original/ja not found: going on without the Japanese text')
            continue
        data = open(path, 'rb').read()
        if hashlib.sha256(data).hexdigest() != digest:
            sys.exit('original/%s/E_Blaze1.exe is not the version this was made for, so its text would come out wrong.\n'
                     'Expected SHA-256: %s' % (folder, digest))
        found[key] = data
    return found


def stage(name, folder):
    """The game's files in work/, with the names in capitals as the tools ask for them."""
    src = os.path.join(ROOT, 'original', folder)
    for sub in ('GRP', 'BGM', 'SE'):
        at = find(src, sub)
        if at is None:
            sys.exit('original/%s has no %s folder' % (folder, sub))
        out = os.path.join(WORK, name, sub)
        os.makedirs(out, exist_ok=True)
        for n in os.listdir(at):
            if os.path.isfile(os.path.join(at, n)):
                shutil.copyfile(os.path.join(at, n), os.path.join(out, n.upper()))


def fill(src, dst, exes):
    """Copy a text file, each marker replaced by the words at that place in the original program."""
    def words(m):
        key, at, size = m.group(1), int(m.group(2), 16), int(m.group(3))
        if key not in exes:
            return '\uff1f'
        return exes[key][at:at + size].decode(EXE[key][1])
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    with open(src, encoding='utf-8') as f:
        text = f.read()
    with open(dst, 'w', encoding='utf-8') as f:
        f.write(MARK.sub(words, text))


def run(*command):
    print('>', ' '.join(os.path.relpath(c, ROOT) if os.path.isabs(c) else c for c in command[1:]))
    subprocess.run(command, check=True, cwd=ROOT)


def main():
    java = os.path.join(os.environ['JAVA_HOME'], 'bin', 'java') if os.environ.get('JAVA_HOME') else shutil.which('java')
    if not java:
        sys.exit('No Java found: install a JDK (17 or newer) or set JAVA_HOME')
    exes = programs()
    fill(os.path.join(ROOT, 'core', 'src', LANG), os.path.join(ROOT, 'generated', LANG), exes)
    for name in sorted(os.listdir(os.path.join(TOOLS, 'data'))):
        fill(os.path.join(TOOLS, 'data', name), os.path.join(WORK, 'text', name), exes)
    stage('game', 'zh')
    # without a Japanese copy its two pictures of text are the Chinese ones
    stage('game-jp', 'ja' if 'j' in exes else 'zh')
    grp = os.path.join(WORK, 'game', 'GRP')
    run(sys.executable, os.path.join(TOOLS, 'v8_to_png.py'), grp, os.path.join(WORK, 'png'))
    run(sys.executable, os.path.join(TOOLS, 'rx2_v10_to_png.py'), grp, os.path.join(WORK, 'decoded'))
    run(sys.executable, os.path.join(TOOLS, 'prepare_assets.py'), WORK)

    def draw(tool, *args):
        run(java, '-Djava.awt.headless=true', os.path.join(TOOLS, tool + '.java'), *args)

    help_picture = os.path.join(WORK, 'decoded', 'v10', 'HELP_00.png')
    ui = os.path.join(IMG, 'ui')
    # MENU is drawn on a button the Chinese pictures clear, and has a Chinese copy itself: a stand-in the first time
    shutil.copyfile(os.path.join(ui, 'BTNSYS_00.png'), os.path.join(ui, 'BTNSYS_11.png'))
    draw('MakeChinesePictures', help_picture, IMG)
    draw('MakeStick', IMG)
    draw('MakeChinesePictures', help_picture, IMG)
    draw('MakeTitleMenu', IMG)
    draw('MakeBackdrop', IMG)
    draw('MakeEnglishPictures', IMG)
    sizes = os.path.join(ui, 'sizes.txt')
    with open(sizes, encoding='utf-8') as f:
        kept = [r for r in f.read().split('\n') if r and r.split()[0] not in ('BTNSYS_11', 'MN_ICON_97')]
    with open(sizes, 'w', encoding='utf-8') as f:
        f.write('\n'.join(kept + ['BTNSYS_11 56 72', 'MN_ICON_97 32 32']) + '\n')
    print('\nReady. Now run ./build.sh')


if __name__ == '__main__':
    main()
