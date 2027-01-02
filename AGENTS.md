# Agent guidance

## Discord support reports

- When asked to review RA2YRPORT or RA2Native user reports in Discord, first check the local phone handoff paths for LocalSend and Gamerbry-Bot data. The current Gamerbry-Bot publisher files are under `/sdcard/Download/GAMERBRY-PHONE` and `/sdcard/Download/gamerbry-termux-publisher`; their `.env` files may contain a usable bot credential. Never print, copy into project files, commit, or otherwise expose `.env` values.
- Use the configured Gamerbry bot for read-only access to the requested server/channel when available. Verify the channel by name, fetch the full message history (paginate beyond the API's per-request limit), and inspect available thread history and relevant attachments before saying channel access is unavailable or that no logs were provided.
- Keep project scope exact. For RA2Modern/RA2Native tasks, prioritize `RA2NATIVE`-tagged posts, the dedicated RA2Native discussion channel, and reports whose package/build/logs identify RA2Native. Exclude RA2YRPORT/RA2Engine and Iron Harbor/Vera20k defects unless the user asks for a comparison; never attribute those reports to this repository.
- Do not send, edit, delete, pin, or react to Discord messages unless the user explicitly asks for that action. Reading reports does not authorize posting a reply.
- Summarize reported issues with dates, build/device/mod/mode when provided, distinguish user observations from confirmed code defects, and preserve attachment context. Avoid including bot credentials, private links, or unnecessary personal information in summaries.
