"""Reads back the QR codes written by ShareTest: qr_check.py <file> (needs opencv-python-headless and numpy)."""
import sys, cv2, numpy as np
ok = n = 0
for block in open(sys.argv[1], encoding='utf-8').read().split('#')[1:]:
    text, *rows = block.strip('\n').split('\n')
    m = np.array([[0 if c == '1' else 255 for c in r] for r in rows], np.uint8)
    img = cv2.resize(cv2.copyMakeBorder(m, 4, 4, 4, 4, cv2.BORDER_CONSTANT, value=255), None, fx=8, fy=8, interpolation=cv2.INTER_NEAREST)
    got = cv2.QRCodeDetector().detectAndDecode(img)[0]; n += 1; ok += got == text
    if got != text: print('ECHEC', len(rows), repr(text), repr(got))
print(f'QR : {ok}/{n} relus')
