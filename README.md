# FaceSkin AI (Kotlin Native + TFLite + ML Kit + Supabase)

Aplikasi Android **Kotlin Native** untuk deteksi penyakit kulit wajah (*on-device* TFLite + Google ML Kit) dengan penyimpanan riwayat berbasis **Supabase**.

- **Package / Application ID**: `iffan.budhi.deteksiwajah`
- **Model AI**: `skin_disease_mobilenetv2.tflite` (6 kelas: Eksim, Herpes, Rosacea, Jerawat, Flek Hitam, Normal)
- **Repository Utama (Flutter, Backend Flask, Notebook Colab & Laporan Pengujian)**: [uas-kb-faceskin-ai](https://github.com/budhiiffan-cloud/uas-kb-faceskin-ai)

## Fitur Utama
1. **Kamera Langsung di Kotak Foto (CameraX)** + tombol putar kamera depan/belakang & pilihan **Galeri**.
2. **Validasi Kualitas Foto Otomatis**: menolak foto **bukan wajah**, **terlalu gelap/*backlight***, dan **terlalu buram** (*Laplacian Variance*) sebelum diprediksi.
3. **Deteksi Wajah & *Bounding Box* (Google ML Kit `ACCURATE`)** + klasifikasi *offline* TFLite + *progress bar* probabilitas 6 kelas.
4. **Riwayat Pemeriksaan (Supabase)**: menyimpan hasil beserta foto ber-*bounding box* ke tabel `public.skin_scan_history`, dilengkapi dialog detail saat item riwayat diketuk serta tombol hapus.

## Sumber Dataset
- **Tautan Dataset**: [Skin Assessment Dataset (Kaggle)](https://www.kaggle.com/datasets/jhirshaikh/skin-assessment-dataset) (`jhirshaikh/skin-assessment-dataset`)
- **Kelas yang Digunakan (6 Kelas)**: `acne`, `Rosacea`, `Eczema`, `dark_spots or Hyperpigmentation`, `Herpes`, dan `normal`.
- **Kurasi & Pembagian Data**: File berawalan `aug_` disaring keluar agar hanya citra asli yang digunakan, lalu dibagi secara *stratified* menjadi **70% train / 15% val / 15% test** pada notebook [`training_faceskin_mobilenetv2.ipynb`](training_faceskin_mobilenetv2.ipynb).
