# Astra repository maintenance

Review the public repository details with each Astra fix. Update the affected Features, compatibility, setup instructions, and screenshots locally alongside the code. Keep the English and Arabic README sections and third-party notices aligned with the app.

`.github/publication.json` records the GitHub About description, website, topics, social preview image, and prepared release. Keep unreleased user-facing changes in `docs/releases/unreleased.md`. When packaging a version, use versioned release notes and update the publication record with the signed APK's filename, size, and SHA-256. Keep the signed APK in local build or workspace output as the GitHub release asset.

Include the related code, docs, and publication record when preparing a commit. Run the configured Git hooks normally. Whenever the changes are published to `origin/main`, sync the affected About settings and Social Preview from the local record, including when a Git hook pushes the commit. Publish any prepared new version with its signed APK and local release notes. Verify the pushed commit, the updated GitHub settings, and any published release assets.
