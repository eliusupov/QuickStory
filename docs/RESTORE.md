# Restore on a new PC

Everything needed to keep working lives in two places:

- **Git** (`github.com/eliusupov/QuickStory`, branch `master`) holds the server, the server WZ XML (`wz/`), the docs and
  the sources of every client tool (`tools/hd`, `tools/ijl`, `tools/item-lock-sellall`, `tools/userinfo-tooltip`, `tools/nimble-tooltip`, ...).
- **Google Drive** (rclone remote `gdrive:`, folder `quickstory-backups/`) holds what git does not:
  - `MapleStory/`: a copy of `D:\games\MapleStory`, made with `rclone copy`. It includes:
    - the client (`*.wz`, `MapleStory.exe`, the dlls, `config.ini`);
    - `edits/`, the client dlls that are actually installed;
    - HaRepacker and HaCreator;
    - `Server/porting-resources` (the pristine v84 carve);
    - `Server/Cosmic` with its ignored files (`logs/client-truth.log`, `models/`, the memdump);
    - the older SQL dumps.
    - It leaves out `Server/wz-merge`: staging output that can be rebuilt with `docs/work-plan/WZ-MERGE-PROCEDURE.md`.
  - `quickstory-db-backups/cosmic-YYYYMMDD-HHMM.sql.gz`: dumps of the `cosmic` database.
  - `claude-global/CLAUDE.md`: the global Claude instructions (copy to `%USERPROFILE%\.claude\`).

## Steps

1. Install Amazon Corretto 21 (set `JAVA_HOME`), MySQL Server 9.x (root/root), rclone (`winget install Rclone.Rclone`), Hamachi, Git.
2. `rclone config` → new Google Drive remote named `gdrive`.
3. `rclone copy gdrive:quickstory-backups/MapleStory D:\games\MapleStory`
4. Bring the repo up to date:
   ```
   cd D:\games\MapleStory\Server\Cosmic
   git fetch origin
   git reset --hard origin/master
   ```
   If the folder is missing, run `git clone https://github.com/eliusupov/QuickStory D:\games\MapleStory\Server\Cosmic` instead.
5. Database:
   ```
   mysql -uroot -proot -e "CREATE DATABASE cosmic"
   gzip -dc cosmic-....sql.gz | mysql -uroot -proot cosmic
   ```
   Use the newest dump.
6. Build and run the server:
   ```
   mvnw -o -q package -DskipTests
   ```
   If there is no Maven cache yet, drop `-o`. Then run `launch.bat`.
7. Hamachi MTU task: see the Hamachi note in `CLAUDE.md` (`Server/tools-local/hamachi-mtu.ps1`).

## Working on the client

- WZ edits: `docs/work-plan/WZ-MERGE-PROCEDURE.md`, using HaRepacker from `D:\games\MapleStory\harepacker`.
- Client dlls: build from `tools/<name>/` (e.g. `tools/item-lock-sellall/build.cmd`; `tools/hd/README.md`), then copy them into `D:\games\MapleStory\edits\`.

## Refresh the backup

Push to git, then:

```
mysqldump -uroot -proot --single-transaction --routines --triggers --events cosmic | gzip > cosmic-YYYYMMDD-HHMM.sql.gz
rclone copy cosmic-YYYYMMDD-HHMM.sql.gz gdrive:quickstory-backups/quickstory-db-backups
rclone copy D:\games\MapleStory gdrive:quickstory-backups/MapleStory --exclude "Server/wz-merge/**" --exclude "Server/Cosmic/target*/**" --exclude "Server/Cosmic/build/**" --exclude "**/__pycache__/**"
```
