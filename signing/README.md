`release.jks.enc` is the app's signing key, encrypted with AES-256 (PBKDF2, 600k iterations) under a random
high-entropy password that exists only as the GitHub Actions secret `HOS_SIGNING_PASSWORD`. Every release must be
signed with this key, or phones will refuse to update the installed app.
