# App Store release notes

The customer-facing notes for each App Store version of Sous Chef for iOS,
newest first. This file is the only source for the App Store's "What's New";
generate that copy with `pnpm ios:release-notes <version>[,<version>…]` and
don't hand-edit a different version in App Store Connect. `--full` prints every
detail line instead of the compact list.

Each version has `### New`, `### Improved` or `### Fixed` sections of entries
written as `- **Title**: what the customer can now do, notice, or retry.` Keep
titles short, since the compact App Store copy lists only them. A feature
release can instead open with an `### App Store` section: written copy that
highlights the release, printed as-is in place of the list of titles. Include
recognizable bug fixes, but never architecture, frameworks, vendors or other
implementation detail; that belongs in [CHANGELOG.md](../CHANGELOG.md).

## 1.4.0

### App Store
Cook hands-free with Siri. With flour on your hands, say "Next step in Sous Chef" to hear the next step and how long your timers have left, while cook mode turns the page for you. Siri also knows which recipe you're looking at, and on iOS 27 it can open or search your recipes without a set phrase.

### New
- **Hands-free cooking**: While cooking, say "Next step in Sous Chef", or ask for the previous step or to repeat it. Siri reads the step and how long each timer has left, and cook mode follows along.
- **Search recipes by voice**: On iOS 27, ask Siri to search Sous Chef for a recipe and the Recipes tab opens with the matches.

### Improved
- **Siri sees what you see**: Siri knows which recipe you're looking at or cooking.
- **Spotlight**: The food you have and your shopping list now show up in Spotlight alongside your recipes, and stay up to date as you edit.
- **Siri suggestions**: Starting a recipe or adding to your list in the app helps Siri suggest it next time.

## 1.3.2

### App Store
Recipes now recognize what's in your pantry by its full store name. Scan "Pasture Raised Brown Eggs" and your flan knows you have eggs, while egg noodles or garlic salt still don't count. Recipes that use yolks and whites also take the right number of eggs when you cook.

### Fixed
- **Pantry matching**: A recipe's "eggs" now counts the eggs you scanned, like "Pasture Raised Brown Eggs, 12 ct", and the same goes for other foods with longer store names. Ingredients that are a different food, like egg noodles, garlic salt or canned chicken, still don't count.
- **Separated eggs**: Recipes that use yolks and whites crack each egg once, so cooking takes the right number of eggs from your pantry.

## 1.3.1

### App Store
Pick up where you left off. Close cook mode, or the app, in the middle of a recipe, and a bar above the tabs takes you back to your step with your timers still running.

Also in 1.3.1:
• Clear the whole shopping list at once, or select a few items and delete them together.
• After you add the week's shortages, the plan shows what's already on your shopping list.
• No more "Carrot" next to "Carrots" on the list.
• More items land in the right aisle.
• Cook timers keep a steady tick when you change steps.

### New
- **Resume cooking**: Close cook mode, or the app, in the middle of a recipe and pick up where you left off. A bar above the tabs shows your step and next timer, and your timers keep running.

### Improved
- **Clear the list**: Start fresh with Clear list in the shopping menu, or tap Select items to pick a few and delete them together. Undo brings them all back in one go.
- **Week's shopping**: After you add the week's shortages, the plan shows what's already on your list and adds only the rest.
- **Shopping aisles**: More items land in the right aisle, like chilies under Produce and garlic powder under Spices.

### Fixed
- **Duplicate list items**: Adding the week's shortages tops up "Carrots" instead of adding "Carrot" beside it.
- **Cook timers**: Countdowns keep a steady tick when you change steps.

## 1.3.0

### App Store
A livelier Community! Browse what's new, trending and most liked, or see which recipes you can cook with what's already in your pantry. Like recipes, rate the ones you've made, leave a tip for the next cook and follow the cooks you love.

Also new in 1.3:
• Smarter pantry: new items go to the fridge, freezer or pantry on their own, and restocking something you ran out of refills it instead of adding a copy.
• Saved recipes stay current: when a cook improves a recipe you saved, choose whether to update your copy.
• Share a recipe link with anyone. It opens right in Sous Chef.
• On iPhone Duo held upright, Pantry is one screen with At a Glance tiles on top. Tap one to filter the list.

### New
- **Community feed**: Browse New, Trending, Top and From your pantry, filter by tag, search, and keep scrolling for more. Every recipe shows its photo, rating and likes.
- **Cook from your pantry**: Community recipes sorted by how much you already have, with what's missing.
- **Likes, ratings and tips**: Like recipes, and after cooking one, give it stars and leave a tip for the next cook.
- **Follow cooks**: Open a cook's profile to see their recipes, and follow them to get their newest in Following.
- **Updates to saved recipes**: When a cook improves a recipe you saved, choose whether to update your copy.
- **Share a recipe link**: Send a community recipe to anyone; the link opens in Sous Chef.
- **Pantry placement**: New items go to the fridge, freezer or pantry on their own, with the reason shown, and follow the location you're filtering by.
- **Refill instead of duplicate**: Adding or scanning something you ran out of offers to refill it instead of adding a new item.

### Improved
- **Pantry on iPhone Duo**: Unfolded and held upright, Pantry is one screen with At a Glance tiles on top that filter the list.
- **Out of stock**: Items you ran out of sit in their own section after the storage locations.
- **Your community profile**: Add a bio, see My shared recipes, and unpublish a recipe from its menu.
- **Reporting**: Report a recipe or a tip from inside the app, or hide a recipe without reporting it.
- **Close buttons**: Settings, Ask Sous Chef and other sheets close with an X.

### Fixed
- **Recipe ideas**: Stopping a draft or cancelling the editor takes you back to your prompt with your text still there.

## 1.2.1

### App Store
Sous Chef now works better with larger text sizes. Lists, cards and At a Glance rearrange to fit bigger text instead of squeezing words, on iPhone and iPhone Duo, and setup scrolls so every button stays in reach.

### Fixed
- **Larger text**: With a bigger text size, lists, cards and At a Glance rearrange to fit instead of breaking words across lines.
- **Setup with larger text**: The welcome screens scroll at the largest text sizes, so you can always reach Start cooking.

## 1.2.0

### App Store
iPhone Duo is here! Sous Chef now supports iPhone Duo. Unfold it and Sous Chef spreads out: your week sits beside what you can cook, so you can drag a recipe straight onto Tuesday's dinner, and your pantry opens with everything at a glance.

Also new in 1.2:
• Drag to plan: in Cook, drag recipes onto breakfast, lunch or dinner, and drag planned meals to another day.
• Recipes and Shopping at a glance: tap a number beside your recipes or list to show just those.
• Pantry at a glance: what's in stock and where, how fresh it is, what to use soon, and what you can cook right now.
• Sort your pantry by name, what expires first or what you added last.
• Smarter barcode scans: the amount, servings, storage spot and category fill themselves in, and a 12-pack comes in as 12 cans.
• Cook on the counter: prop your iPhone Duo half open and the steps stand up while ingredients and timers sit on the flat half.
• Hold it upright, too: your week or the numbers at a glance sit on the top half and your list on the bottom, so propped like a laptop, what you read stands up and what you tap lies within reach.
• Recipe ideas and imports can use Private Cloud Compute for better results, and ideas now follow what you ask for with a different dish each time.

### New
- **Drag to plan**: On an unfolded iPhone Duo, iPad or iPhone on its side, Cook shows your week beside what you can cook. Drag a recipe onto a day's breakfast, lunch or dinner, drag a planned meal to another day, or tap an empty meal to pick a recipe.
- **Recipes at a glance**: Beside your recipes: how many you can cook now, which are almost there, quick, favorites, popular this week or month, newly added and your tags. Tap any of them to show just those recipes.
- **Shopping at a glance**: Beside your list: how much is in the cart, what each aisle holds (tap one to show just that aisle), what the week's meals still need and which recipes the list makes cookable.
- **Pantry at a glance**: Beside your pantry list: how much is in the pantry, fridge and freezer, how fresh it is, what to use soon, what's in stock by category, recipes you can cook now and this month's used and thrown away.
- **Two-pane cooking**: Unfolded, cook mode keeps the ingredients beside the steps and highlights the ones the current step uses, and a recipe sits beside its ingredients and method.
- **Sort your pantry**: Sort the pantry by name, what expires first or what you added most recently.
- **Cook on the counter**: Prop your iPhone Duo half open like a laptop and the steps stand up facing you, with ingredients and big timers on the flat half.
- **Upright on iPhone Duo**: Unfolded and held upright, Sous Chef splits at the fold too. Recipes, Cook, Shopping and Pantry show the week or at a glance on the top half and the list on the bottom, so propped like a laptop, what you read stands up facing you and what you tap lies on the counter. A recipe or cook mode spans both halves, with the steps on top and the ingredients below.
- **Smarter barcode scans**: Scanning a product fills in how much is in the package, ready to count as cans, by weight or as one box, with a stepper for more packages. It also suggests the pantry, fridge or freezer, shows servings, nutrition per serving and labels like vegan or gluten-free, and remembers how you named and counted a product last time.

### Improved
- **Private Cloud Compute**: On iPhones with Apple Intelligence, importing recipes and recipe ideas can use Private Cloud Compute for more capable results, while your kitchen stays private. Choose in Settings > Intelligence and Lookups.
- **Recipe ideas**: Ideas now follow what you ask for, even when cooking from your pantry, and suggest a different dish each time instead of repeating one. Your Pantry or Anything choice is remembered.

## 1.1.2

### App Store
Kitchens shared with your household now include everything already in them, not just what was added or changed after you started sharing. Shake to undo now has its own switch in Settings, off unless you turn it on, and it takes a real shake, so setting your iPhone down hard no longer offers to bring something back. The optional Undo button after a delete now sits just above the tab bar.

### Improved
- **Shake to undo setting**: Shake to undo has its own switch in Settings, and it now takes a real shake, so setting your iPhone down hard no longer offers to bring something back.
- **Undo button**: The optional Undo button after a delete now sits just above the tab bar.

### Fixed
- **Shared kitchens**: Someone joining your kitchen now sees everything in it. Items that hadn't changed since an earlier version could be left out of iCloud until they were edited.

## 1.1.1

1.1.1 (21) was withdrawn from App Review and never released; its fix shipped
in 1.1.2, whose What's New covers both versions.

### App Store
Fixed importing structured recipe data. Paste recipe data copied from a website or an AI chat, and Sous Chef now brings in the steps, servings, time, nutrition and tips correctly instead of turning every line into a step.

### Fixed
- **Structured recipe data**: Recipe data pasted from a website or an AI chat now comes in with its steps, servings, time, nutrition and tips instead of one step per line.

## 1.1.0

### App Store
Households are here! Share your kitchen with family or roommates so everyone can pitch in, see what's in stock and know what's for dinner. Invite someone from Settings > Household, and changes sync through iCloud in moments.

Also new in 1.1:
• Plan your week: plan meals by day, then add whatever's missing to your shopping list in one go.
• Timers that ring: Sous Chef finds the timers in your recipe steps, so you can start one with a tap while you cook, or set your own. They ring like alarms, even in silent mode, and count down on the Lock Screen.
• Use it up: an optional daily reminder of food that expires soon, with recipes that use it.
• New widgets: tonight's meal, food to use soon and your shopping list on your Home Screen and Lock Screen.
• Shake to undo: deleted something by mistake? Shake your iPhone to bring it back.

Plus a monthly count of food used and thrown away, simpler Settings, better cookbook scans, and fixes for cooking across units and recipe edits.

### New
- **Share your kitchen**: Invite family to your kitchen from Settings. Everyone in the household sees and edits the same pantry, recipes, shopping list and meal plan, synced through iCloud. Each person needs an iPhone, iPad or Mac and their own Apple ID.
- **Plan your week**: Plan meals by day in Cook, see what each needs from your pantry, and add the week's shortages to your shopping list.
- **Custom cook timers**: Set a timer on any step with a kitchen-timer dial, quick-add buttons and an optional name.
- **Timers that ring like alarms**: Cook timers ring through silent mode and Focus until you stop them, and every timer also sends a notification. If you don't allow alarms, timer notifications still come through Focus as Time Sensitive.
- **Timers on the Lock Screen**: Running timers count down on the Lock Screen and in the Dynamic Island, show when they'll be done, and say "Done" when they finish, even if you stop the alarm without opening Sous Chef. Long timers read like "2 hr, 59 min", and with four or more timers the Lock Screen shows how many more are running.
- **Use it up**: An optional daily reminder lists food that expires soon, and Cook's Use it up list shows recipes that use it.
- **New widgets**: Tonight's Meal, Use Soon and Shopping List widgets for the Home Screen and Lock Screen.
- **Shake to undo**: Deleted something by mistake? Shake your iPhone to bring it back. You can also turn on an Undo button in Settings.
- **Used or thrown away**: Pantry shows how much dated food you used up or threw away this month. When something past its date runs out, choose Used or Thrown away, and it stays in your pantry as Out. Food that runs out drops its old expiry date, so restocking it starts fresh.

### Improved
- **Simpler Settings**: Settings is organized into a few groups, and shows whether notifications, alarms and Live Activities are on.
- **Notifications during setup**: The welcome screens explain expiry reminders and timers and ask for permission up front.
- **Fewer repeat reminders**: Expired food is mentioned until the day after its date, instead of in every reminder until you remove it.

### Fixed
- **Better cookbook scans**: Scanning a cookbook page keeps each ingredient and step on one line, handles side-column ingredients, uses the intro as the description instead of step 1, and fills in servings, time and nutrition.
- **Recipe edits stay put**: Swiping down on a recipe you're adding or editing no longer closes it and loses your changes. Tap Cancel to discard them.
- **Cooking across units**: Cooking a recipe in grams from a pack in pounds, or in millilitres from a cup, uses up the pack instead of leaving a sliver or asking for a little more. Cook also warns when food that expires soon is measured in a unit the recipe can't use.
- **Safer server sign-in**: Your Sous Chef server sign-in is only sent to your server, and connecting over plain HTTP to a server outside your home network asks first.
- **Safer recipe imports**: Huge pages and photos no longer freeze the app; oversized photos are skipped.
- **Finish cooking**: At the end of cook mode, after updating the pantry, Finish is the button that ends cooking.

## 1.0.3

1.0.3 (1) went to TestFlight only and was never released on the App Store. Its
security fixes and the Finish button shipped in 1.1.0.

## 1.0.2

### App Store
Bug fixes and improvements.

### Improved
- **Build number**: Tap Version in Settings to show the build number.

### Fixed
- **Community recipe pages**: Pages no longer drag sideways, and wide photos fill their frames without stretching or scrolling the page.
- **Cook mode**: The ingredients section is labelled Ingredients instead of Mise en place.

## 1.0.1

### App Store
Bug fixes and improvements.

- Save recipes to Sous Chef straight from the Share sheet in Safari and other apps
- Save recipes with Siri and Shortcuts
- Clearer cooking, shopping and recipe import screens
- Stability fixes

### New
- **Save from the Share sheet**: Share a recipe page from Safari or another app to Sous Chef, then tap Open Sous Chef to review it.
- **Siri and Shortcuts**: Save Recipe from Link and Save Recipe from Text actions, and "Save this recipe to Sous Chef".

### Improved
- **Clearer screens**: Cooking counts the ingredients left to gather, putting shopping away shows each item on one row, and a failed recipe import offers Cancel.
- **Mac**: Sous Chef on a Mac opens with a sidebar.

## 1.0

The first App Store release. A first version has no What's New.
