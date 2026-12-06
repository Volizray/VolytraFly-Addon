# VolytraFly

A [Meteor Client](https://github.com/MeteorDevelopment/meteor-client) addon that adds **VolytraFly**, a movement
module built around elytra flight: configurable acceleration curves, gentle landings, player/projectile avoidance,
autopilot, inventory management, and more.

Built from the [Meteor Addon Template](https://github.com/MeteorDevelopment/meteor-addon-template).

## Features

VolytraFly is organised into setting groups:

- **General** - horizontal/vertical speed and acceleration curves, max-height limit, no-crash raycasting,
  no-unloaded-chunks, stop-in-water, insta-drop, fall multiplier, auto take-off, and the rubberband speed cap
- **Mapping** - Pauses flight until nearby chunks finish loading. The **exploration** option starts from where you are and moves outwards on its own. If you move yourself, the start point resets and exploration begins again from where you stop
- **Building Mode** - Eases your speed down when blocks are nearby. **Schematic targeting** flies you to the nearest block of a loaded Litematica schematic that you have in your inventory. **Shulker Seek** flies you to the nearest shulker box when you run out of blocks.
- **Bypass Mode** - Makes elytra flight behave closer to normal vanilla flying in case of stricter anti-cheat in the future (also very good at getting you through objects that slow you down). It will now only start moving forward when you want it to (except in cobwebs, where it moves you out on its own)
- **Endless Elytra** - Gives your elytra infinite durability by swapping it for a chestplate just before the server would wear it down (needs a chestplate in your inventory). Speed is limited to 2.999 in this mode. There is also the option to only activate Endless Elytra while you're stationary
- **Player Avoidance System** - Automatically moves you away from players and other threats. Predictive Avoidance can now also try to extrapolate against spears, so the faster a player with a spear is moving, the earlier avoidance will move you out of the way (so long as they're heading your way)
- **Landing** Anti-Slam slows your fall as you approach the ground.
- **Inventory** - Replaces a worn-out elytra, optional chest-swap, keeps a hotbar slot stocked with fireworks
- **Autopilot** - Automatically flies forward - the simplest of the auto features
- **Autohighway** - Automatically locks to a highway and either guides you towards or away from the centre of the world while avoiding obstacles.
- **Autonav** - Automatically travels to selected coordinates while avoiding obstacles. Coordinates can be input, or you can use Xaero's world map to select a location
- **Visuals** - HUD elements and visuals for the module
- **Overdrive** - Applies a lil' bit of dark magic to warp the acceleration curve and achieve near-instant max speed

Additional modes have their own keybinds

VolytraFly comes with its defaults set to the best settings for playing on 6b6t. For some extra fun, I strongly recommend trying out Player Avoidance, Overdrive, and the new Auto features!

## Development

- Targets Minecraft 1.21.11 (Meteor 1.21.11, built with Mojang's official names instead of Yarn), needs JDK 21
- Run the `Minecraft Client` config in your IDE to test
- Source is under `src/main/java/com/volytrafly`. The module itself is `VolytraFly` and the individual features are the `Flight*` classes next to it. HUD code is in `hud/`, the Autonav planner in `autonav/`

## License

See [LICENSE](LICENSE) (CC0).

## 0.1.3 Changes:

- Addition of "Endless Elytra" mode which gives elytra infinite durability through swapping between elytra and a chestplate
- Addition of "Schematic Targeting" and "Shulker Seek" options to Building Mode - these automatically direct you to parts of a schematic that you have the blocks for, so a printer can place them (you'll still need a printer to actually print), and then returns to a shulker once you've run out
- Addition of "Exploration" option to Mapping Mode - this moves outward on its own to fully map an area
- Addition of "Predictive avoidance" to Player Avoidance, on by default. This predicts the trajectories of players with spears and reacts accordingly. The faster a spear is heading towards you, the sooner you'll be moved
- VolytraFly now has its own unique menu (there's still the option to use the standard Meteor menu if you prefer it)
- VolytraFly's code structure has been largely reworked due so many new features being added since the first version
- New visuals added for Autonav (a box on the screen to show route progress, estimated time to arrive and the coords you selected)
- New visuals added for Mapping Mode and Exploration (highlights rendered chunks, shades them in and keeps them active when Exploration is on)
- Autonav has been significantly improved, allowing you to make longer routes with fewer problems
- Autohighway and Schematic Targeting now run off Autonav's route logic.
- Auto take-off now works much faster
- Bypass Mode has been tweaked so that it won't start right away - this should make it more useable as an alternative flight mode!