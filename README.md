
## Monitoring Layar

Saat proktor menekan **Lihat layar**, aplikasi meminta persetujuan MediaProjection kepada siswa. Jika disetujui, foreground service menampilkan notifikasi permanen dan mengirim video tanpa audio melalui WebRTC.

URL API debug dikonfigurasi melalui `CBT_API_BASE_URL` di `app/build.gradle.kts`. Untuk emulator gunakan `http://10.0.2.2:8080/api`; untuk perangkat fisik gunakan alamat LAN server.

Capture berhenti saat submit, expired, force-submit, atau service dihentikan. Penghentian screen sharing ketika ujian masih aktif dicatat sebagai pelanggaran `screen_share_stopped`.
