# HSRP OCR Scanner — Android App

A high-speed Indian HSRP (High Security Registration Plate) vehicle number plate scanner that uses CameraX + ML Kit OCR to detect, validate, and save plate numbers locally with **Excel export** capability.

---

## ✨ Features

| Feature | Description |
|---|---|
| 📷 Real-time Camera | CameraX at 1080p with continuous autofocus |
| 🔍 Fast OCR | ML Kit on-device text recognition at ~12 FPS |
| ✅ Smart Validation | Multi-pass validation with aggressive OCR error correction |
| 📊 Excel Export | Export all scanned data as a professional `.xlsx` file |
| 💾 Local Storage | Room DB stores all records locally |
| 🔊 Audio Feedback | Beep + voice announcement on detection |
| 📍 GPS Location | GPS coordinates attached to each scan |
| 🔁 Duplicate Detection | 30-second window prevents re-saving same plate |
| 🌙 Dark Mode | Material 3 dark theme with HSRP green accent |
| 📋 Scan History | Recent scans list in the app |

---

## 🏗 Architecture

```
┌─────────────────────────────────────────────────────┐
│                    MainActivity                      │
│  ┌────────────┐  ┌──────────────┐  ┌─────────────┐ │
│  │ CameraX    │→ │ TextAnalyzer │→ │ PlateValid  │ │
│  │ 1080p      │  │ (~12 FPS)    │  │ ator        │ │
│  └────────────┘  └──────────────┘  └──────┬──────┘ │
│                                           │         │
│  ┌────────────────────────────────────────▼───────┐ │
│  │           LocalRepository                      │ │
│  │  ┌──────────────┐    ┌─────────────────────┐   │ │
│  │  │ Room DB      │    │ Excel Export         │   │ │
│  │  │ (storage)    │    │ (Apache POI .xlsx)   │   │ │
│  │  └──────────────┘    └─────────────────────┘   │ │
│  └────────────────────────────────────────────────┘ │
└─────────────────────────────────────────────────────┘
```

---

## 🚀 Setup Instructions

### Prerequisites

- Android Studio Hedgehog (2023.1.1) or later
- Android device with camera (API 24+, Android 7.0+)
- USB debugging enabled on device

### Step 1: Open Project

Open the project folder in Android Studio:
```
File → Open → Navigate to the project directory
```

Wait for Gradle sync to complete. If prompted, accept any SDK downloads.

### Step 2: Build & Run

1. Connect your Android device via USB
2. Enable USB Debugging (Settings → Developer Options → USB Debugging)
3. In Android Studio, select your device from the toolbar
4. Click **Run ▶** (or Shift+F10)
5. Grant Camera and Location permissions when prompted

---

## 📱 How to Use

1. **Open the app** — camera starts automatically
2. **Point at a plate** — align within the green scanning frame
3. **Wait for detection** — the app processes ~12 frames/second for fast detection
4. **Plate appears** — number is shown in the bottom card with a beep
5. **Auto-saved** — data is saved locally to the device
6. **Export** — tap "Export" to save all records as an Excel file
7. **Share** — the app offers to share the Excel file via any app
8. **View history** — tap "History" to see recent scans

---

## 📊 Excel Export

The Export button generates a professional `.xlsx` file saved to your **Downloads** folder with:

- **Title header** with report name
- **Generation timestamp** and total record count
- **Styled columns**: Sr. No., Vehicle Number, Date, Time, Latitude, Longitude
- **Alternating row colors** for readability
- **Bold plate numbers** for quick scanning
- **Summary footer** with totals

After export, a share dialog lets you send the file via WhatsApp, Email, Drive, etc.

---

## 🔧 Supported Plate Formats

| Format | Example | Description |
|---|---|---|
| Standard | `KA01AB1234` | State + District + Series + Number |
| BH Series | `22BH1234AA` | Bharat (national) series |
| Temporary | `KA01T1234` | Temporary registration |
| Diplomatic | `45CD1234` | Diplomatic/consular corps |

### Valid State Codes
AP, AR, AS, BR, CG, GA, GJ, HR, HP, JH, JK, KA, KL, MP, MH, MN, ML, MZ, NL, OD, PB, RJ, SK, TN, TS, TR, UP, UK, WB, AN, CH, DD, DL, DN, LD, PY, LA

---

## 📦 Project Structure

```
app/src/main/java/com/hsrp/ocr/
├── MainActivity.kt           # Main UI + orchestration
├── HSRPApplication.kt        # App-level initialization
├── camera/
│   └── CameraManager.kt      # CameraX 1080p + continuous AF
├── ocr/
│   ├── TextAnalyzer.kt        # ML Kit frame analyzer (~12 FPS)
│   └── PlateValidator.kt      # Multi-pass validation + OCR cleanup
├── data/
│   ├── PlateRecord.kt         # Room entity
│   ├── PlateDao.kt            # Data access queries
│   ├── AppDatabase.kt         # Room database
│   └── LocalRepository.kt     # Save + Excel export logic
├── location/
│   └── LocationHelper.kt      # GPS coordinates
├── ui/
│   ├── ScanOverlayView.kt     # Custom scanning overlay
│   └── PlateHistoryAdapter.kt # History RecyclerView adapter
└── util/
    └── SoundFeedback.kt        # Audio feedback (beep + TTS)
```

---

## 🔑 Key Dependencies

| Library | Version | Purpose |
|---|---|---|
| CameraX | 1.3.4 | Camera lifecycle + analysis |
| ML Kit Text Recognition | 16.0.1 | On-device OCR |
| Apache POI | 5.2.5 | Excel (.xlsx) export |
| Room | 2.6.1 | Local SQLite storage |
| Coroutines | 1.8.0 | Async operations |
| Material 3 | 1.11.0 | UI components |
| Play Services Location | 21.1.0 | GPS |

---

## ⚡ Performance Optimizations

- **1080p camera**: Higher resolution = sharper text = better OCR accuracy
- **12 FPS analysis**: 80ms throttle for fast detection (vs typical 5 FPS)
- **2-frame confirmation**: Only 2 consecutive detections needed (fast confirmation)
- **Multi-candidate tracking**: Tracks top 5 candidates simultaneously with accumulated confidence
- **Three-pass validation**: Strict → standard corrections → aggressive corrections
- **Expanded OCR corrections**: 15+ character substitution mappings (D↔0, A↔4, Q↔0, etc.)
- **Block + line processing**: Analyzes ML Kit text blocks and lines independently
- **5-second cooldown**: Same plate won't re-trigger detection for 5 seconds
- **30-second dedup**: Same plate won't be re-saved within 30 seconds
- **Continuous autofocus**: AF + AE + AWB metering for varying conditions
- **Sliding window OCR**: Extracts plates from any position in detected text (length 8-13)

---

## 🐛 Troubleshooting

| Issue | Solution |
|---|---|
| Camera black screen | Check camera permission in Settings |
| OCR not detecting | Ensure good lighting, hold device steady |
| Export fails | Check storage permissions on older Android versions |
| Build fails | Run `File → Invalidate Caches / Restart` in Android Studio |
| ProGuard issues | Check `proguard-rules.pro` for keep rules |

---

## 📄 License

**Proprietary License — All Rights Reserved.**

This software is the intellectual property of the author. Unauthorized copying, distribution, modification, or use of this software, in whole or in part, is strictly prohibited without prior written permission from the author. See [LICENSE](LICENSE) for full terms.
