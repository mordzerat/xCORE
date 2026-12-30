# Contributing to xCORE

Help is welcome: bug reports, test results from other computers, ideas, texts and code.

## Before your first change

1. Read the [contributor agreement](CONTRIBUTOR-AGREEMENT.md). In short: what you contribute belongs
   to xCORE for good and cannot be taken back. You are named as a contributor, and you may keep
   using your own work in any way you like.
2. Add your line to [CONTRIBUTORS.md](CONTRIBUTORS.md) in your first pull request. It is your
   signature; without it a change cannot be accepted, and the check "Signature" stays red.

For a larger change, open an issue first, so that nobody works for nothing.

## Report a bug

Say what you did, what happened and what you expected. Include your xCORE, Starsector and Java
versions, your CPU, your other mods, and every line with `xCORE` in it from
`starsector-core/starsector.log`, plus the error itself. Say whether it also happens with
`xcoreThreads` set to `1`. Remove personal folder names from the log first.

## Set up and check

Use Windows, PowerShell 7 and Starsector 0.98.5a-RC10. Set `STARSECTOR_HOME` to the game
folder and `JAVA_HOME` to a JDK 17 or newer that supports `--release 17`, including JDK 28.
You can override either path with `-Game` or `-Jdk`.

```powershell
./build.ps1 -Test
```

Run the full suite locally before opening a pull request. It needs the installed
game, so GitHub does not run it. See [Development](docs/DEVELOPMENT.md) for the build and
[job scheduling checks](docs/DEVELOPMENT.md#stress-test-background-jobs).

## What a change needs

- It works on the unmodified game with its own Java 17, without any other mod.
- If it moves more work to other threads, the pull request says which data that work shares and how
  it is protected, and it has been through the stress run in [Development](docs/DEVELOPMENT.md).
- If it is meant to be faster, it comes with measurements taken with one game client open.
- It covers one topic, and the pull request says what changes for the player.
- It contains no passwords, keys, private addresses or folders of your computer.
- It contains no files from Starsector or other mods.
- Parts from someone else are named with their source and license, and so are parts an AI tool wrote.

Code counts only in a pull request. Please do not post code in issues or comments; it cannot be used
from there.
