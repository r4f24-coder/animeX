# Arena Ninja (mesin game 2D yang bisa dimodifikasi)

Semua isi game ada di `app/src/main/assets/` dan bisa diubah tanpa menyentuh kode.

## Menambah karakter
1. Salin `characters/kaze.json` menjadi `characters/namabaru.json`.
2. Ubah isinya (id, name, color, maxHp, speed, jumpPower, width, height).
3. Isi `basicAttack` dan daftar `skills` dengan id dari `skills.json`.
   Skill urutan ke-1, ke-2, ke-3 dipakai tombol 1, 2, 3.
4. Pakai karakter itu lewat `game.json` ("player" atau "enemy").
5. (Opsional) gambar sendiri: taruh PNG di `sprites/` lalu tambahkan
   `"sprite": "namafile.png"` di JSON karakter. Pakai gambar buatanmu sendiri.

## Menambah skill (skills.json)
Jenis (type):
- `melee`: damage, cooldown, range, duration, knockback
- `projectile`: damage, cooldown, speed, lifetime, size, color, knockback
- `dash`: damage, cooldown, distance, duration, knockback

## Tata letak tombol
- Di dalam game: tekan EDIT, geser tombol/joystick, tekan OK (tersimpan otomatis).
- Lewat file: ubah `layout.json` (x, y = posisi 0..1 di layar, radius = ukuran).
  Jika sudah pernah mengedit di dalam game, tekan RESET agar layout.json terbaru dipakai.
