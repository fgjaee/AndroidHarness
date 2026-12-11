# Native Google Drive integration — implementation assignment

Status: planned, not implemented. Build on the optimized AndroidHarness branch; isolate changes in a feature branch. Do not merge into main or trigger CI until local tests pass.

## Goal
Add Settings → Google Drive alongside GitHub. After initial account consent, the agent can inventory, upload, resume, verify and prepare approved storage cleanup without Rclone or FolderSync. First use case: MessageRestoreHelper SMS/MMS archives and device backups, including files larger than 20 GB. Preserve all existing app settings and execution profiles.

## Authentication
- Use Google Identity Services Android AuthorizationClient and Drive REST API v3. Developer must register the Android OAuth client against the actual package and stable signing certificate SHA-1, enable Drive API and configure consent. Document one-time developer setup and identify prerequisites explicitly. No shared Rclone credentials or confidential client secret embedded in APK.
- Connect, select account, show quota and permission status, disconnect and reauthorize. Obtain fresh access tokens silently when Google permits. If consent is needed, request user interaction rather than repeatedly failing.
- Default to drive.file for files created or explicitly selected by the app. Separately offer wider read-only inventory access for pre-existing backups if the user approves. Do not imply drive.file can list the whole Drive. Document scope and verification requirements.
- No OAuth credentials, session URLs, or private backup content in model prompts or logs.

## Transfer engine
- Streaming, resumable uploads, no whole-file buffering and no unnecessary local staging copies. Support >20 GB and Long byte offsets. Persist upload jobs and server-confirmed offsets. Handle 308, expired sessions, 401, 403, 429, quota failures, cancellation, exponential backoff and process restart.
- Foreground transfer mechanism as appropriate for Android; progress, pause/resume, Wi-Fi and charging preferences. Network transfers operate outside the LLM loop.
- List and search permitted files, paginated metadata, create folders, quota status, copy-only upload, download to explicit destination, independent verification.
- Compare local byte size and SHA-256 or MD5 to independent remote files.get metadata; if checksums unavailable, stream remote content to hash or mark unverified. Name and size alone do not authorize cleanup.
- Persistent manifest binds account, remote file ID, local path, size, modification time, hash and verification status. Recheck source and remote before cleanup; avoid duplicates, collisions and silent overwrites.
- Respect scoped storage and root/Shizuku access boundaries. Root-readable files require an authorized bounded stream or explicit staging path. Never export arbitrary private app data or credentials.

## Agent integration
- Tools: drive_status, drive_list, drive_search, drive_mkdir, drive_upload, drive_transfer_status, drive_verify, drive_download. Make relevant tools available in Economy without unnecessarily inflating every prompt. Reuse the tool registry, permission checks, task checkpoints and settings UI.
- Backup workflow inventories user-selected XML, ZIP, MessageRestoreHelper archives and VDBackup folders. Distinguish archive integrity, restoration status and cloud verification. No remote-delete tool in first version.
- Local deletion is a separate explicit approval; only verified remote copies with unchanged sources qualify. Never delete originals automatically, incomplete uploads or active app data.

## Tests and acceptance
Mock resumable HTTP transfers with >2 GiB offsets, 308 range, process restart, token refresh, retry, quota, duplicate filename, checksum mismatch and expired session. Test authorization cancellation, queue persistence, Economy availability, approvals and no secret logging. Run regression suite, produce APK with stable signing if available, document physical-device checks. Real account consent and real upload must be verified separately; do not claim success from mocks.
Update HANDOFF.md and docs/DEV_CHECKLIST.md.

## References
- https://developer.android.com/identity/authorization
- https://developers.google.com/workspace/drive/api/guides/manage-uploads
- https://developers.google.com/workspace/drive/api/reference/rest/v3/files

Implementation instruction: inspect current architecture first; reuse existing components. Implement and test actual code in milestones, commit separately. Report any developer OAuth/signing setup blocker, and continue independent work.
