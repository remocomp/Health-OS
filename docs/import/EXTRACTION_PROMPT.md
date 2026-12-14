# Prompt for preparing an import with an outside assistant (optional)

Attach the report files and the blank template, then paste:

> Transcribe each report verbatim into the supplied schema. Use the collection date, preserve qualifiers, units, intervals and page numbers. Never guess, convert, combine, diagnose or identify a patient in the manifest. Use null for missing context. Return JSON only.

Then put the JSON (named `HealthOS_Import.json`) and the originals (in an `originals/` folder) into one ZIP and import it in the app. The app validates the file, checks every row against the original, and nothing is used until you confirm it.
