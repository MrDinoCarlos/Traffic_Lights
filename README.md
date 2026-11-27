# Traffic Lights

Configurable traffic signals and controller cabinets for Paper. The cabinet, placement catalog and editors open as dedicated Minecraft screens. The resource pack supplies illustrated controls and an embedded 3D catalog with four viewing angles. **Preview in world** shows the installation at its intended position.

## Build and install

With JDK 25, run `./gradlew build` (`.\gradlew.bat build` on Windows). The three JARs go to `build/libs/` and use the plugin version from `gradle.properties`.

| Paper versions | JAR |
| --- | --- |
| 26.1.1 and 26.1.2 | `traffic_lights-v.<version>+mc.26.1.X.jar` |
| 26.2 | `traffic_lights-v.<version>+mc.26.2.jar` |
| 26.3 | `traffic_lights-v.<version>+mc.26.3.jar` |

Install the JAR for your server's version group in its `plugins/` directory. `./gradlew runServer` starts a local Paper 26.3 development server.

## Place and link signals

1. As an operator or a player with `trafficlights.admin`, run `/traffic design` to collect assemblies, bare supports and heads in free hotbar slots. Scroll or press a slot number to switch pieces. Aim at the ground for a support or at an existing post or arm for a head. Right-click to place the previewed piece repeatedly. Use the swap-hands key to rotate and sneak with that key to switch an overhead arm's side or rotate other pieces in smaller steps. Left-click to reopen the palette. Use the drop key in world or over a piece in the inventory to discard it, or run `/traffic design clear` to clear the palette. For direct wall placement, run `/traffic design wall` and aim at a vertical surface.
2. To adjust a placed assembly, aim at the base, run `/traffic edit` and choose **Preview in world**. Sneak and right-click a preview head to grab it and adjust it by aiming. Right-click the preview base or use `/traffic resume` to return to setup and save.

3. Right-click the cabinet or aim at it and use `/traffic edit`. Open **Connect a signal**, choose a signal and confirm with **Connect to controller**. New controllers use a linked vehicle head to establish the road axes, including at diagonal junctions. Heads facing along the same axis share a turn, including opposite approaches. The perpendicular axis gets the other turn.
4. Open **Phase cycle** to see the duration and effective states for each phase. With manual routing, select a phase to edit its name, duration and signal states. **Order and trigger** adjusts its position and when it runs. **Save phase** applies the draft.

Placed posts and gantry uprights have invisible collision one Minecraft block wide. You can still fit heads with the design tool and interact with crossing buttons. Set `collision.poles: false` in `config.yml` and restart to disable collision. Old plugin barriers are removed as their chunks load.

Use `/traffic box [name]` and `/traffic signal <support> <head> [name]` for quick placement. Aim at a cabinet and run `/traffic select`, then aim at a signal base and run `/traffic link` or `/traffic unlink`. Aim at the base or cabinet for `/traffic remove`. Removing a cabinet turns its signals off and leaves their supports in place. Placements, links and programs are stored in `plugins/Traffic_Lights/traffic.json`.

Automatic routing runs the phases for the axes that have vehicle heads, with an amber transition and one second of all-red clearance. A vehicle head must face within 35° of either axis in either direction. Heads outside that range stay red. Amber beacons remain dark in the automatic program. By default, a pedestrian crossing gets a walk and flashing clearance sequence after the road it crosses turns red. All vehicle signals stay red during the pedestrian sequence. To make crossings wait for a request, open **Signal routing** and choose **Require push button**. Players can then request a crossing by right-clicking a pole with a pedestrian head, and admins can use **Crossing requests** in the controller editor.

To enable automatic routing on an existing controller, open **Signal routing** and select **Detect directions automatically**. For a separate turn-arrow phase or to program a beacon, choose **Use manual program**, set a group in the head editor and assign states for that group in **Phase cycle**. The first switch to manual on a new controller assigns heads with default groups to the detected road axes. Older controllers and subsequent switches use the saved manual program and head groups. In custom programs, use consecutive stages with the same demand group to complete a requested sequence. Groups omitted from a stage show red, where the head has a red lamp.

The available modes are automatic, maintenance, fault, all-red and off. Set the maintenance and fault aspects independently to flashing amber, flashing red, red or dark. To simulate a wiring fault, enable **Use redstone as fault input** and power the controller's support block or the block directly above it. Removing power returns an automatic controller to its program after a brief all-red interval. This input is sampled while the cabinet's chunk is loaded.

### Position a head in the world

Aim at the base of an existing signal and run `/traffic edit` to open its setup. In **Preview in world**, sneak and right-click a head to pick it up. From the head editor, **Move in world** works for a head you are adding as well.

- Aim to move the head. Scroll to adjust the setting shown in the action bar.
- Use the swap-hands key, F by default, to switch between yaw, tilt, roll and distance. Sneak for finer movement and rotation.
- Left-click to place the head in your draft. Sneak and left-click to cancel the move.
- Open setup with `/traffic resume`, then choose **Save signal** or **Place in Minecraft** to commit the draft.

## Automatic resource pack

Traffic Lights requests its pack when a player joins. The pack adds the dashboard and catalog graphics, textured signal heads, active and inactive LED optics, galvanized supports and the controller cabinet. The cosmetic model changes apply per player after Paper reports a successful resource-pack load. The fallback uses native block materials and keeps the same signal states and controls. Set `required: true` to require the pack when Traffic Lights handles delivery.

While the pack is active, Minecraft's shared dialog notice uses an information icon. The button still opens the built-in notice.

Example for a public server in `plugins/Traffic_Lights/config.yml`. Replace the example address with the IP or hostname your players use and allow TCP access to the configured pack port.

```yaml
resource-pack:
  enabled: true
  public-address: '203.0.113.10'
  bind-address: '0.0.0.0'
  port: 8254
  public-port: 0
  required: false
  use-nexo: true
```

For a local test use `public-address: 'localhost'`. Use `public-port` when the port players connect to differs from the local listener port, such as a router forwarding public TCP 9254 to local TCP 8254. Restart after changing this configuration.

When Nexo is active and `use-nexo` is true, Traffic Lights registers its ZIP under `Nexo/pack/external_packs/` and requests a rebuild when the ZIP changes. Nexo uses its own hosting and dispatch settings. Enable `Pack.dispatch.send_on_join` so Paper reports the combined pack's result during gameplay, and use `send_on_reload` to dispatch rebuilds to connected players. [Nexo resource-pack configuration](https://docs.nexomc.com/configuration/resourcepack)

## Model previews

See the [mounting and model previews](docs/README.md). The preset post follows the supplied FBX proportions. The nominal overhead arm is 6 blocks high and its two heads sit over adjacent lanes. Use the left or right arm or gantry variant to match the side on which the support stands.

The supplied FBX and Blockbench sources are preserved. The static preview renders illustrate the packed geometry and placement. A private preview in Minecraft shows the game materials, positions and live aspects.

## Translations

Set `language: es_es` in `plugins/Traffic_Lights/config.yml` and restart the server to use Spanish. English is the default and supplies any missing translations.

Edit the server's translation files under `plugins/Traffic_Lights/lang/`. On startup the plugin creates the bundled language files and adds missing keys to them and to `config.yml`. Existing entries are kept on the first migration. Later upgrades update a value when it still matches the previously bundled default and keep local edits and extra keys. Keep `.bundled-defaults/` with the plugin's data when migrating to another server.

In MrDinoBot, use `src/main/resources/lang/en_us.yml` as the English master and `src/main/resources/lang/{locale_lower}.yml` as the locale path template. Keep the YAML keys and named placeholders such as `{version}` intact. Place exported catalogs back at their repository paths before building the JARs.
