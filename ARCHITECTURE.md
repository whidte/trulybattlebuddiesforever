# Truly Battle Buddies Forever (`trulybattlebuddiesforever`) Architecture

Standalone addon mod for `trulybestfriends` implementing pure-RPG pet attribute training and the 6-pet trait system.

## Branches
- `1.21.1` (NeoForge `21.1.228`, Java 21): `D:\trulybattlebuddiesforever` (depends on `com.whidte.trulybestfriends:trulybestfriends:1.0.0-1.21.1`)
- `master` (Forge `47.4.20`, Java 17): `D:\trulybattlebuddiesforever-master` (depends on `fg.deobf('com.whidte.trulybestfriends:trulybestfriends:1.0.0-1.20.1')`)

## Packages (`com.whidte.trulybattlebuddiesforever`)
- `TrulyBattleBuddiesForever` — mod entry, lifecycle/combat event bindings
- `config` — `TraitConfig`, `TraitConfigManager` (`config/trulybattlebuddiesforever_traits.json`)
- `registry` — `PetTraitDefinition`, `PetTraitManager` (`data/<ns>/pet_traits/*.json`, 9 built-in traits)
- `data` — `PetTraitData`, `PetRuntimeCache`, `PlayerStatCapSavedData`
- `training` — `ExactXpUtil`, `TraitMath`, `PetStatCapService`, `PetAttributeModifierApplier`, `PetTrainingService`
- `combat` — `InvulnAttackerTracker`, `SquadScannerService`, `TraitProcDamageUtil`, `PetCombatTickHandler`, `PetEffectSourceTracker`, `PetHurtEventHandler`, `PetAttackEventHandler`
- `mixin` — `EntityCollisionMixin`, `LivingEntityCombatMixin`, `MobEffectTickMixin`, `TrulyScreenCustomTabLayoutMixin`
- `network` — `NetworkHandler` (6 C2S/S2C packets)
- `client` — `ClientTraitCache`, `TrainingAttributeRowOverlay`, `TraitsSideTabExtension`

## Verification Tests (`src/test/java`)
- `TrainingFormulaSmokeTest`
- `SquadScalingSmokeTest`
- `TraitCombatMathSmokeTest`
- `TraitDatapackJsonSmokeTest`
