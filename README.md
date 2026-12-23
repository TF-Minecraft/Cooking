# Cooking

> From farm and pasture to a shared table in TF-Minecraft.

Cooking makes food an interactive part of everyday life. Players grow and gather ingredients, care for livestock, prepare meals using kitchen furniture, and serve dishes whose quality, freshness, and variety matter to their character's diet.

## Features

- **Working kitchens** — fry, boil, prepare sauces and soups, and bake with cookware, heat sources, and fuelled ovens. Leaving food cooking too long can burn it.
- **Food preparation** — milling stones, mixing bowls, butter churns, sausage makers, and baking trays provide different ways to transform ingredients.
- **Sandwiches** — lay a slice of bread on a cutting board, add spreads, cheese and vegetables, close it with another slice and pick it up. Its fillings name it, and its food, quality and freshness come from its layers (`sandwiches.yml`).
- **Pizzas** — place a pizza peel, put dough on it, spread a paste and add cheese, vegetables, fruit, sausage and spices, then carry the peel into a lit oven to bake. A baked pizza is taken off a slice at a time. Its toppings name it, and its food, quality and freshness come from its layers (`pizzas.yml`).
- **Serving and sharing** — plate dishes, ladle soup into bowls, and carve foods into portions for the table.
- **Quality and freshness** — ingredient quality and composition influence finished dishes, while aging and food tags carry preparation history through the kitchen.
- **Farming and husbandry** — crop fertility and harvest quality sit alongside animal care, breeding, genetics, and produce collection.
- **Fish and seafood** — turn supported catches into cooking ingredients that keep their catch size; fish of one kind and quality stack whatever their size.
- **Character nutrition** — meals feed a character's food reserve and influence diet quality, with variety rewarding a broader selection of ingredients.
- **MMOItems crafting stations** — the `cooking{item="seafood(type=seafood_whole;origin=Salmon)",amount=64,display="Salmon"}` ingredient takes Cooking food, plus the plain items Cooking converts on pickup (a fresh catch counts as the salmon it becomes). `item` is a `c.` path without the prefix and must name a food `type`; quality and tags filters work too. Cooking claims those items before MMOItems' `vanilla{}` type, so use `cooking{}` for salmon, wheat, sugar, beef and the other converted foods. Cancelling a queued craft refunds the least the line accepts: its lowest quality, aged out unless the line pins that tag.

### Guild husbandry

`/animals` shows the active character's animals, the account total and the selected guild's usage. `/animals guild` lists shared animals and their IDs. Personal primaries use one account place across all characters (default 15). Each guild has the greater of 15 places and 10 per distinct member account. Only personal animals of its own characters count alongside guild property. A specialist guild takes precedence over a realm, with UUID order breaking ties. Explicit co-owners use no places and grant no access to their own guilds.

Use a renamed Ownership Token. If the account is full, repeat the click within 15 seconds to confirm a guild claim. A full guild blocks new claims. Changes in membership and inheritance can leave a group over capacity. Existing animals stay. Members can care for, inspect, harvest, ride and breed shared animals. Personal owners and guild leaders manage their respective animals and equipment.

Look at an animal or insert its UUID after the action. Use `/animals donate`, `transfer <player>`, `assign <player>`, `release` or `unshare <player or character UUID>`, then `/animals confirm <code>`. The online recipient must use `/animals accept <code>` for transfers and assignments. Run unshare without a target while looking at the animal to see stored character IDs, including offline co-owners. Existing co-owners stay unless removed. They can leave through inspection. Remove shares before releasing. Relink old sharing tokens with the current manager.

Staff can use `/animals stats` and `/animals recovery`. A missing guild incarnation leaves its assets protected. After independently verifying a disband, run `/animals disband <animal UUID>` and confirm. Use `/animals recover <animal UUID> <player>`, confirm and have the recipient accept. Guild service outages block these operations. The SQLite tables `guild_animals` and `animal_audit` record provenance and changes.

Before upgrading, keep a consistent SQLite backup including committed WAL data. The schema addition leaves personal rows intact. Older versions do not recognize guild property. Before downgrading, stop the server and reconcile guild assets and later ownership changes on a copy. Never roll a populated farm back by dropping the new tables or restoring an old database over newer player data.

## A complete food journey

Crops are planted outdoors under open sky, beneath the glass roof of a greenhouse, or under a low pergola of slabs, stairs and signs. A harvest can become flour, dough, bread, or part of a cooked dish. Milk and meat enter their own preparation chains, and the result can be served through furniture as well as carried as food items. Cooking connects these activities into a shared system for farmers, cooks, and diners.

## Messages

Every text players and staff see is in `messages.yml`, except the names and lore of items. The server's copy only holds what it changes, `messages-default.yml` beside it lists every text and is rewritten at each start. `/cooking reload` reads it again and reports mistakes. Needs TLibs 2.9.0 or newer.

## Documentation

[Project documentation](https://github.com/TF-Minecraft/Docs/blob/main/projects/Cooking/README.md)

Technical documentation is maintained in [TF-Minecraft/Docs](https://github.com/TF-Minecraft/Docs).

## Tests

With Java 21 and the [build dependencies](https://github.com/TF-Minecraft/Docs/blob/main/projects/Cooking/README.md#build-and-dependencies) prepared, run:

```sh
mvn -B --no-transfer-progress clean verify
```

The JUnit 5 suite covers food parsing and items, crops, husbandry, nutrition,
fishing and configuration loading, using MockBukkit and Mockito where Bukkit or
plugin APIs are involved. Build and release CI run the same verification. The
Build workflow uploads Surefire results from `target/surefire-reports/`. JaCoCo
requires 100% line coverage across all production classes, with no coverage
exclusions. HTML and XML
reports are `target/site/jacoco/index.html` and `target/site/jacoco/jacoco.xml`,
and the Build workflow uploads that directory.
The tests do not replace checking kitchens, crops and livestock on a live Paper
server with the pinned integrations.

## License

Copyright (c) 2026 TF-Minecraft contributors.

TF-Minecraft-authored material in this repository is licensed under the
[Artistic License 2.0](LICENSE). Third-party dependencies and bundled material
retain their own licenses.
