---
description: Keep 1.21.1 (NeoForge) and 1.20.1 (Forge) branches synchronized when making changes.
---

# Branch Synchronization Rule

- Whenever modifying the `1.21.1` NeoForge branch (`D:\trulybattlebuddiesforever`), **always synchronize the corresponding changes to the `1.20.1` Forge branch (`D:\trulybattlebuddiesforever-master`) in the same task**, unless the user explicitly states the change is for `1.21.1` only.
- Adapt loader and version differences when syncing:
  - `1.21.1` (`D:\trulybattlebuddiesforever`): NeoForge `21.1.228`, Java 21, `BuiltInRegistries`, `META-INF/neoforge.mods.toml`, no Mixin refmap.
  - `1.20.1` (`D:\trulybattlebuddiesforever-master`): Forge `47.4.20`, Java 17, `ForgeRegistries`, `META-INF/mods.toml`, Mixin AP refmap (`trulybattlebuddiesforever.refmap.json`) and `reobfJar`.
- For Mixins targeting non-obfuscated mod classes (such as `trulybestfriends`), keep `remap = false` on `@Mixin` and injectors on both branches, and place client-only Mixins in the `"client"` array of `trulybattlebuddiesforever.mixins.json`.
- Before finishing, run `.\gradlew.bat check` (and `jar` when producing/updating mod JARs) on **both** branches and report verification results for both.

# Git Commit Rule

- 每次向 Git 仓库提交并推送到远程分支（`master` / `1.21.1`）时，提交备注（commit message）必须使用中文撰写。
