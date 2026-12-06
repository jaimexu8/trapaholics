# LuckPerms group definitions for trapaholics (ARCHITECTURE.md §6).
#
# Applied by scripts/luckperms/setup.sh over RCON. This file is the source of
# truth: each run (re)sets every node below in place, then setup.sh unsets any
# node the groups have in MariaDB that is NOT listed here. No `clear` (groups
# would be empty on a live server until re-added). Only `creategroup`,
# `setweight`, `setdisplayname`, `parent add` and `permission set` (contexts
# world=/server=) are allowed; setup.sh diffs against exactly these.
# (Users and their group memberships are NOT touched.)
#
# Contexts: world=survival | world=survival_nether | world=survival_the_end |
#           world=creative | world=creative_nether | world=creative_the_end.
# Nodes without a world context apply everywhere.
# NO explicit false nodes (they beat admin's *), except admin's explicit
# opt-out nodes below (setup.sh allows only ALLOWED_FALSE_NODES).
#
# Multiverse 5 teleport (finer perms on by default for new installs):
#   multiverse.teleport.self.w.<world>
# Access: multiverse.access.<world>
# Gamemode: Multiverse-Core enforce-gamemode forces players into each world's
# gamemode unless they have mv.bypass.gamemode.<world> (Multiverse-Core 5.8.2
# node name). Admin `*` includes it, so admins keep their current gamemode.
# Inventory bypass stays OFF (Multiverse-Inventories enable-bypass-permissions:
# false) so admin `*` does NOT skip the survival/creative inventory swap.

# --- groups ------------------------------------------------------------------
lp creategroup builder
lp creategroup admin

lp group default setweight 0
lp group builder setweight 50
lp group admin setweight 100
lp group builder setdisplayname Builder
lp group admin setdisplayname Admin

# =============================================================================
# default — everyone. Minimal. NO FAWE / VoxelSniper / WorldEdit anywhere.
# =============================================================================
# Chat / utilities (everywhere).
lp group default permission set essentials.msg true
lp group default permission set essentials.r true
lp group default permission set essentials.list true
lp group default permission set essentials.help true
lp group default permission set essentials.rules true
lp group default permission set essentials.motd true

# TPA (EssentialsX) + per-world-group spawn/home (trapaholics-spawn).
lp group default permission set essentials.tpa true
lp group default permission set essentials.tpahere true
lp group default permission set essentials.tpaccept true
lp group default permission set essentials.tpdeny true
lp group default permission set essentials.tpacancel true
lp group default permission set trapaholics.spawn true
lp group default permission set trapaholics.home true
lp group default permission set trapaholics.sethome true
lp group default permission set trapaholics.delhome true

# /survival and /creative (bukkit aliases → mv tp ll:<world>, Multiverse-Inventories
# last-location destination). Multiverse 5 finer teleport: self + type + world name:
# type `ll` for the aliases, type `w` for plain `/mv tp <world>`.
# Access to every world (portals, /survival returning to a nether/end spot), but
# plain `/mv tp` only to survival and the creative dimensions: never directly into
# survival_nether / survival_the_end (setup.sh fails if either node appears).
lp group default permission set multiverse.access.survival true
lp group default permission set multiverse.access.survival_nether true
lp group default permission set multiverse.access.survival_the_end true
lp group default permission set multiverse.access.creative true
lp group default permission set multiverse.access.creative_nether true
lp group default permission set multiverse.access.creative_the_end true
lp group default permission set multiverse.teleport.self.w.survival true
lp group default permission set multiverse.teleport.self.w.creative true
lp group default permission set multiverse.teleport.self.w.creative_nether true
lp group default permission set multiverse.teleport.self.w.creative_the_end true
lp group default permission set multiverse.teleport.self.ll.survival true
lp group default permission set multiverse.teleport.self.ll.creative true
lp group default permission set multiverse.core.list.worlds true

# GriefPrevention claims — survival worlds only (plugin Mode.creative*=Disabled).
lp group default permission set griefprevention.createclaims true world=survival
lp group default permission set griefprevention.claims true world=survival
lp group default permission set griefprevention.abandonallclaims true world=survival
lp group default permission set griefprevention.trapped true world=survival
lp group default permission set griefprevention.givepet true world=survival
lp group default permission set griefprevention.unlockdrops true world=survival
lp group default permission set griefprevention.ignore true world=survival
lp group default permission set griefprevention.createclaims true world=survival_nether
lp group default permission set griefprevention.claims true world=survival_nether
lp group default permission set griefprevention.abandonallclaims true world=survival_nether
lp group default permission set griefprevention.createclaims true world=survival_the_end
lp group default permission set griefprevention.claims true world=survival_the_end
lp group default permission set griefprevention.abandonallclaims true world=survival_the_end

# LibreLogin Next: player login commands (ARCHITECTURE.md §5.9). Staff
# /librelogin commands stay admin-only.
lp group default permission set librelogin.command.login true
lp group default permission set librelogin.command.register true
lp group default permission set librelogin.command.changepassword true
lp group default permission set librelogin.command.premium true
lp group default permission set librelogin.command.cracked true
lp group default permission set librelogin.command.2fa true

# Frameify map art: create only. `get` has no owner check (copies anyone's art),
# `place` is disabled in config.toml, manage/delete/admin stay admin-only.
lp group default permission set frameify.create true

# Creative: build by hand only (gamemode forced by Multiverse). No FAWE nodes.

# =============================================================================
# builder — inherits default; FAWE + FastAsyncVoxelSniper in creative worlds ONLY.
# No essentials.tp: that allows /tp to any player without asking (use /tpa).
# =============================================================================
lp group builder parent add default

# FAWE builder limits (config/patches/minecraft/fawe-limits.json → limits.builder).
# FAWE's fawe.permpack.basic (selections, region ops, generation, brushes, tools,
# clipboard, schematics, history) — NOT worldedit.*, so admin-only nodes are
# simply not granted. Never add explicit false nodes.
lp group builder permission set fawe.limit.builder true world=creative
lp group builder permission set fawe.permpack.basic true world=creative
lp group builder permission set fawe.bypass.regions true world=creative
lp group builder permission set voxelsniper.sniper true world=creative
lp group builder permission set voxelsniper.brush.* true world=creative
lp group builder permission set voxelsniper.% true world=creative
lp group builder permission set essentials.speed true world=creative
lp group builder permission set fawe.limit.builder true world=creative_nether
lp group builder permission set fawe.permpack.basic true world=creative_nether
lp group builder permission set fawe.bypass.regions true world=creative_nether
lp group builder permission set voxelsniper.sniper true world=creative_nether
lp group builder permission set voxelsniper.brush.* true world=creative_nether
lp group builder permission set voxelsniper.% true world=creative_nether
lp group builder permission set essentials.speed true world=creative_nether
lp group builder permission set fawe.limit.builder true world=creative_the_end
lp group builder permission set fawe.permpack.basic true world=creative_the_end
lp group builder permission set fawe.bypass.regions true world=creative_the_end
lp group builder permission set voxelsniper.sniper true world=creative_the_end
lp group builder permission set voxelsniper.brush.* true world=creative_the_end
lp group builder permission set voxelsniper.% true world=creative_the_end
lp group builder permission set essentials.speed true world=creative_the_end

# =============================================================================
# admin — everything, everywhere (except picking up items while vanished).
# `*` includes mv.bypass.gamemode.*, so admins keep their gamemode across worlds.
# =============================================================================
lp group admin permission set * true
# Explicit false nodes allowed on admin (checked by setup.sh ALLOWED_FALSE_NODES):
# - essentials.vanish.pickup: vanished admins don't pick up items.
# - grim.verbose.enable-on-join: keep raw GrimAC debug spam off on join (real
#   alerts stay on via grim.alerts.enable-on-join; /grim verbose still works).
lp group admin permission set essentials.vanish.pickup false
lp group admin permission set grim.verbose.enable-on-join false

lp sync
