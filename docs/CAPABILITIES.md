# What is active (v0.1.0, first milestone)

| Capability | State | Notes |
|---|---|---|
| Lab import via HealthOS_Import ZIP or JSON | Active | Staged, validated, duplicates skipped, conflicts kept, rollback by batch |
| Review of uncertain rows beside the original page | Active | Append-only revisions |
| Lab history, differences, ≥3-draw trend gate | Active | No trend rules ship, so history only |
| Reading PDFs and scans directly (OCR) | Not built | Use the JSON route for now |
| Voice log, English | Active where the phone has Android on-device recognition | Audio mode A; never a cloud recognizer |
| Voice log, Hebrew | Not built | |
| Whisper (whisper.cpp) engine, English | Active after a one time model download | Pinned model revision, SHA-256 verified, audio in memory only |
| Typed log | Active | Same parser as voice |
| Follow-up reminders | Active | One local notification on the due date, generic text |
| Encrypted backup file and verified restore | Active | Manual: save the file to Drive from the picker |
| Automatic Google Drive backup (drive.file) | Not built | Needs a free Google Cloud project and OAuth client |
| Google account binding per vault | Not built | Comes with Drive |
| Fitbit via Health Connect | Active (read only) | Sleep, resting HR, HRV, steps, workouts, SpO2, breathing rate; coverage shown per metric |
| AI providers | Registry only, off | Keys are stored encrypted, never backed up, never used yet |
| Network access | Model download only | One pinned Hugging Face revision, after consent |
| Supplements and medications | Active | Voice: take/started/stopped/increased; dose changes wait for confirmation; append-only revisions |
