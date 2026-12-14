# TestFlight testing notes

Each build uploaded to TestFlight gets an entry here, newest first, headed
`## <version> (<build>)`. `pnpm ios:testflight upload` copies the text under
"What to Test" into the build's **What to Test** field in App Store Connect;
`pnpm ios:testflight print [build]` previews it. Keep entries short and in this
shape, covering only what changed in that build:

```
What to test (please focus here)
- Feature: what's new and the steps to try it.

Fixes to verify
- Problem: what was fixed and how to check it's gone.
```

Leave out a list that has nothing in it. The script adds the
"Build <version> (<build>) — Sous Chef" line at the top and the TestFlight
feedback ask at the end, so don't write either. Bold and code formatting are
dropped, and the whole note must stay under 4,000 characters. App Store
"What's New" copy comes from [RELEASE_NOTES.md](RELEASE_NOTES.md) instead.

## 1.4.0 (41)

### What to Test

What to test (please focus here)
- Hands-free cooking: start cooking any recipe, then say "Next step in Sous Chef". Siri reads the step and any running timers, and cook mode turns the page. Try "Previous step in Sous Chef" and "Repeat step in Sous Chef", and with cook mode closed (the resume bar showing).
- Search (iOS 27): ask Siri to search Sous Chef for a recipe, e.g. "Search Sous Chef for pasta". Recipes opens showing only the matches.
- On screen: with a recipe open or cooking, ask Siri about "this recipe" or to shop for it.
- Spotlight: search for something in your pantry or on your list from the Home Screen. Edit it in the app and search again a few seconds later.
- Opening recipes: "Open Pesto Pasta in Sous Chef" made way for the cooking phrase. On iOS 27, asking Siri to open a recipe should still work; tell us if it doesn't.

## 1.3.2 (40)

### What to Test

Fixes to verify
- Scanned names count: scan eggs (or add "Pasture Raised Brown Eggs, 12 ct") and open a recipe that lists "Eggs", like Flan. It should show you have them, and cooking it takes eggs from that carton.
- Different foods don't count: with only "Egg noodles", "Garlic salt" or "Canned chicken" in the pantry, recipes needing eggs, salt or chicken breasts still show them as missing.
- Yolks and whites: a recipe with "3 egg yolks" and "2 egg whites" uses 3 eggs when you cook it, not 5.

## 1.3.1 (39)

### What to Test

What to test (please focus here)
- Clear the list: in Shopping, open the ⋯ menu and tap Clear list. After you confirm, the list is empty.
- Select and delete: from the same menu, tap Select items, pick a few rows (or Select All), and tap Delete at the bottom. Only those items go, and the list returns to normal. Done leaves without deleting.
- Undo: with the Undo bar or shake to undo on in Settings, clearing or deleting several items brings them all back in one undo.

## 1.3.1 (38)

### What to Test

What to test (please focus here)
- Resume cooking: start a recipe, go a few steps in and start a timer, then close cook mode. A bar above the tabs shows the recipe, your step and the timer; tap it to go back to where you were. Then force-quit the app and reopen it: you should be back in the recipe with the timer still counting.
- Resume from elsewhere: with a recipe set aside, tap the timer on the Lock Screen or its notification, or the recipe's "Resume cooking" button. Starting a different recipe asks before replacing it, and the X on the bar stops cooking.
- Week's shortages: in Cook > This week's plan, tap "Add week's shortages to list". The card should then say everything for the week is on your list, and the confirmation appears at the bottom without covering the card.

Fixes to verify
- Shopping list duplicates: with "Carrots" already on your list, adding a week that needs a carrot tops up or notes that row instead of adding "Carrot" beside it.
- Aisles: add "red chili", "garlic powder" and "tomato sauce" to the list. They should land under Produce, Spices and Condiments.
- Cook timers: start a timer and change steps. The countdown should keep ticking once a second without a hitch.

## 1.3.0 (37)

### What to Test

What to test (please focus here)
- What's New: after updating from 1.2, the 1.3 screen now lists "A smarter pantry" in place of "Updates to saved recipes".

## 1.3.0 (36)

### What to Test

What to test (please focus here)
- New pantry items go to the right place: filter Pantry to Fridge, then scan or add something. The form should open on Fridge. With no filter, typing a name like "milk" or "frozen peas" picks the location for you and says why under the picker.
- Refill instead of duplicate: mark an item Out, then scan or add it again. You should see "Refill this instead of adding a new item", already switched on, and saving restocks the old item.
- iPhone Duo, unfolded and held upright: Pantry is now one screen, with At a Glance tiles at the top. Tap a location or "use soon" tile to filter the list, and tap it again to clear the filter.

Fixes to verify
- Out-of-stock items now sit in their own section after the storage locations, so each location's list matches the count on its tile.
- Tapping a location tile on the Duo no longer crashes.

## 1.3.0 (35)

### What to Test

Fixes to verify
- My shared recipes: a recipe you unpublish leaves the list, and ones unpublished earlier no longer show as "Not shared".

## 1.3.0 (34)

### What to Test

Fixes to verify
- Unpublish: the menu item on your own recipe's page is now "Unpublish" and fits on one line. It's the same word in My shared recipes and the share sheet.

## 1.3.0 (33)

### What to Test

What to test (please focus here)
- Recipe ideas: type a prompt and tap Suggest a recipe. While it's drafting, tap Stop on the Drafting button; you should stay on the prompt with your text still there.
- Let a draft finish, then tap Cancel in the editor and discard it. You should land back on your prompt, not the recipe list. Pasting text and importing a link work the same way.
- The top-left Cancel on these screens is now an X that closes the sheet.

## 1.3.0 (32)

### What to Test

What to test (please focus here)
- Community account button: tap the person icon at the top of Community; it should open your community profile and settings.
- Remove a shared recipe: open one of your own recipes in Community and use the menu, or swipe it in My shared recipes, then confirm it's gone from the feed.
- Report: scroll to the end of someone else's recipe and tap Report this recipe. Your own recipes shouldn't offer it.
- Close buttons: Settings, Ask Sous Chef and the share-to-community sheet now close with an X instead of Done.

## 1.3.0 (31)

### What to Test

What to test (please focus here)
- Community feed: browse New, Trending, Top and From your pantry, filter by a tag, search, and keep scrolling for more.
- Likes, ratings and follows: sign in, like a recipe, tap I made this to rate it and leave a tip, then follow its cook and check Following.
- Saved recipes: save a community recipe, find it in Recipes, and watch for an update notice when its cook changes it.
- Reporting: report a recipe or a tip from its menu; it should disappear for you without opening Mail.
- Your profile: in Settings > Community, add a bio and open My shared recipes.

## 1.2.1 (30)

### What to Test

What to test (please focus here)
- Larger text: turn up Larger Text in Settings > Accessibility > Display & Text Size, then browse Pantry, Shopping, Recipes and Cook, folded and unfolded.

Fixes to verify
- Rows, tiles and At a Glance cards rearrange to fit instead of breaking words letter by letter.
- At the largest sizes, the welcome screens scroll so Start cooking stays reachable.

## 1.2.0 (29)

### What to Test

What to test (please focus here)
- iPhone Duo held upright: unfold and hold it portrait. Recipes, Cook, Shopping and Pantry should show the week or At a Glance on the top half and the list on the bottom. Open a recipe and start cooking; both should fill the whole screen with the steps on top. Prop it like a laptop and try it on the counter.

Fixes to verify
- Opening and closing a recipe upright should slide smoothly, with no blank half and no jump in the header photo.
- Scrolling the bottom half should shrink the tab bar, just like the top half.

## 1.2.0 (28)

### What to Test

What to test (please focus here)
- Barcode scans: scan a few groceries into the pantry. The amount should start as one package (12 cans for a 12-pack, or the size on the label), with fridge, freezer or pantry, category, nutrition and badges like Vegan filled in. Try the count chips and the stepper. Rescan something you've stocked before; it should reuse your name, unit and location.

Fixes to verify
- Recipe ideas: ask for a few ideas in a row. Each should be a different dish, and a specific request (e.g. "chicken soup") should be followed even in From my pantry. The Pantry/Anything choice should stick between visits.

## 1.2.0 (27)

### What to Test

What to test (please focus here)
- Private Cloud Compute: Settings > Intelligence and Lookups should show Private Cloud Compute as available, with Prefer Private Cloud Compute on. Paste or scan a recipe and ask for recipe ideas; imports should be tagged Private Cloud Compute, and results should be at least as good as before.

## 1.2.0 (26)

### What to Test

Fixes to verify
- Shared kitchen: open this build on the owner's iPhone and leave it open for a minute. Everything in the owner's kitchen should then appear on the member's iPhone, not only items edited since sharing started.

## 1.1.2 (25)

### What to Test

Fixes to verify
- Shared kitchen: open this build on the owner's iPhone and leave it open for a minute. Everything in the owner's kitchen should then appear on the member's iPhone, not only items edited since sharing started.
- Shake to undo and the Undo button, as in (24).

## 1.1.2 (24)

### What to Test

Fixes to verify
- Shake to undo: it's off by default. Turn it on in Settings, delete something, then drop your iPhone onto a couch; nothing should happen. A quick shake back and forth should offer to bring it back.
- Undo sheet: its Cancel button is red.
- Undo button: turn on Settings > Undo button after deleting, then delete something. "Deleted … · Undo" appears just above the tab bar.

## 1.2.0 (23)

### What to Test

Fixes to verify
- Shake to undo: with it on, drop or toss your iPhone onto a couch after deleting something; nothing should happen. A quick shake back and forth should still offer to bring it back.
- Undo button: turn on Settings > Undo button after deleting, then delete something. "Deleted … · Undo" appears just above the tab bar.

## 1.2.0 (22)

### What to Test

Fixes to verify
- Shake to undo: it's now off by default. Delete something and shake; nothing should happen. Turn on Settings > Shake to undo, delete again and shake to bring it back.
- Undo sheet: its Cancel button is red.

## 1.1.1 (21)

### What to Test

Fixes to verify
- Pasting recipe JSON: in Recipes, tap + > Paste recipe text and paste schema.org Recipe JSON (the kind ChatGPT writes). Steps, servings, time, nutrition and tips should come in properly instead of one step per JSON line.

## 1.2.0 (20)

### What to Test

Fixes to verify
- Pasting recipe JSON: in Recipes, tap + > Paste recipe text and paste schema.org Recipe JSON (the kind ChatGPT writes). Steps, servings, time, nutrition and tips should come in properly instead of one step per JSON line.

## 1.2.0 (19)

### What to Test

What to test (please focus here)
- What's new: updating from 1.1, the screen now opens with "iPhone Duo is here" and lists pantry sorting. It shows once per version, so if you opened build 18 you won't see it again.

## 1.2.0 (18)

### What to Test

What to test (please focus here)
- iPhone Duo, unfolded: Cook shows your week beside what you can cook. Drag a recipe onto a breakfast, lunch or dinner slot, then drag the planned meal to another day.
- At a glance: unfold on Recipes, Shopping and Pantry. Tap a number (ready to cook, popular, an aisle) and the list beside it shows just those; tap again to show everything.
- Pantry sort: sort the pantry by name, expiry or recently added.
- Cook on the counter: prop the Duo half open in cook mode; steps stand up, ingredients and timers sit on the flat half.

## 1.1.0 (17)

### What to Test

What to test (please focus here)
- What's new: after updating, a screen lists 1.1's new features once. "Set up your household" opens Settings > Household.
- Invitations: invite someone from Settings > Household. The message now shows a Sous Chef link; tapping it on their iPhone opens Sous Chef straight to the join screen.

## 1.1.0 (16)

### What to Test

What to test (please focus here)
- Households: update every device to this build first. In Settings > Household, invite someone from Contacts; they open the link in Messages and join. Edit the pantry, recipes and shopping list on both phones, then remove them or leave.
- Shake to undo: delete a pantry item, recipe or shopping item, then shake your iPhone to bring it back. Settings can also show an Undo button after deleting.
- Recipe ideas: the draft fills in smoothly, then turns into the editor for review.

Fixes to verify
- Confirmations: deleting, discarding and removing people now confirm in a sheet from the bottom.

## 1.1.0 (15)

### What to Test

Fixes to verify
- Scanned recipe steps: rescan a cookbook page. A step number should no longer show up as its own step.

## 1.1.0 (14)

### What to Test

Fixes to verify
- Scanning a cookbook page: photograph a recipe page, especially one with ingredients in a side column. Each ingredient and step should be on one line, the intro should be the description (not step 1), and servings, time and nutrition should fill in.

## 1.1.0 (13)

### What to Test

Fixes to verify
- Recipe edits stay put: import a recipe from a photo, then quickly swipe-delete several steps. The sheet should stay open, dragging it down should bounce back, and Cancel should ask before discarding.

## 1.1.0 (12)

### What to Test

What to test (please focus here)
- Used or thrown away: run dated food out with the Use swipe or the editor. Before its date it counts as used; past its date, choose Used or Thrown away. Pantry shows this month's totals, and Out food drops its old date.
- Timers on the Lock Screen: start four or more timers, including one over an hour. Check "+N more", the "2h 59m" format, and that a timer says Done after you stop its alarm from the Lock Screen.

Fixes to verify
- Cooking across units: cooking grams from a pack in pounds uses up the pack instead of leaving a sliver.
- Fewer repeat reminders: expired food stops appearing in reminders after the day after its date.

## 1.1.0 (11)

### What to Test

Fixes to verify
- Timer alarms: alarms now ring and show on screen instead of only sending a notification. Put the phone on silent, lock it, and let a short timer finish.

## 1.1.0 (10)

What's in it: everything from 1.1.0 (9), plus a reorganized Settings page.

### What to Test

- Settings now opens on a short list of groups (Sync and Storage,
  Notifications, Intelligence and Lookups, Community), each with its own page.
- Check that every setting is still there and easy to find.
- Send us any suggestions or comments on the new layout.

## 1.1.0 (9)

What's in it: everything from 1.1.0 (8), plus fixes for cook timers that
didn't alert and a new place to see your notification settings.

### What to Test

**Cook timers always alert (fix)**
- In build 8, a timer could finish with no alarm, no notification and no
  sound. Every timer now also sends a notification with sound, and still
  rings as an alarm when alarms are allowed.
- Start a short timer, lock the phone, and wait. You should hear it and see
  "... timer is done". With alarms on, you may see both the alarm and a
  notification; tell us if that feels like too much.
- Try it with Sous Chef open, too. You should get a banner with sound.

**Notifications and timers in Settings (new)**
- Open Settings in Sous Chef. "Notifications and timers" should show
  whether Notifications, Timer alarms and Live Activities are On, Off or
  Not set up, and if notification sounds are off.
- If something isn't set up, the button there should ask for it. If
  something is off, "Change in Settings" should open Sous Chef's page in
  the Settings app. Change a switch, come back, and the status should update.

**Onboarding asks for alarms properly (fix)**
- On a fresh install, tap "Turn on notifications" at the end of onboarding.
  You should be asked about notifications and then about alarms. Before,
  the alarm question could be skipped and alarms quietly turned off.

**Cook mode warning (new)**
- With notifications and alarms both off, start a timer. Cook mode should
  say timers can only alert you inside Sous Chef, with a link to Settings.

**Dynamic Island**
- Start a timer and leave the app. Do you see the countdown in the Dynamic
  Island and on the Lock Screen? If not, check whether Live Activities shows
  Off in Sous Chef's Settings and tell us what it says.

**Please send feedback**
- Tell us whether each timer alerted, how you heard it (alarm, notification,
  or nothing), and whether the phone was locked, silent or in a Focus.
  Screenshots of the new Settings section help a lot.

## 1.1.0 (8)

What's in it: everything from 1.1.0 (7), plus a new last onboarding page
that asks for notification and alarm permission up front.

### What to Test

**Notifications page in onboarding (new)**
- Delete Sous Chef and install this build so onboarding shows again. After
  the iCloud page, a "Get a heads-up" page should explain expiry reminders
  and cook timers.
- Tap "Turn on notifications". Sous Chef should ask to send notifications,
  then to schedule alarms, and then open the app. Allow both.
- Settings > Expiry reminders should show the daily reminder already on.
- Start a cook timer. You shouldn't be asked for permission again, and the
  timer should ring like an alarm as in 1.1.0 (7).

**If you tap "Not now"**
- Reinstall and tap "Not now" on that page. Onboarding should finish
  without asking. Starting a cook timer should then ask once, as in
  1.1.0 (7), and the daily reminder should stay off until you turn it on.

## 1.1.0 (7)

What's in it: everything from 1.1.0 (6), plus cook timers that ring like
an alarm.

### What to Test

**Timers ring like an alarm (new)**
- Start any cook timer. The first time, Sous Chef asks to schedule alarms.
  Allow it.
- Put the phone on silent, lock it, and let a short timer finish. It should
  ring like a Clock app timer, through silent mode and Focus, and keep
  ringing until you stop it. The alarm should say "Step 2 is done", or the
  name you gave a custom timer, like "Rice is done".
- Tap Open on the alarm. It should stop ringing and open Sous Chef in cook
  mode. Try Stop (or swipe) too: it should just stop ringing.
- Let a timer finish with Sous Chef open. The alarm should ring on top of
  the app.
- Remove a running timer from the strip at the top. Its alarm shouldn't
  ring. Closing cook mode should also cancel its timers' alarms.
- Run two or three timers at once. Each should ring on its own, and the
  Lock Screen countdown should still list them together.

**If you don't allow alarms**
- Turn Sous Chef off under Settings > Sous Chef > Alarms (or decline the
  prompt). Timers should still alert with a notification and sound, as in
  1.1.0 (6).

## 1.1.0 (6)

What's in it: everything from 1.1.0 (5), plus a fix for a crash when tapping
a finished cook timer's notification.

### What to Test

**Tapping timer notifications (fixed)**
- Start a cook timer (a step's own timer or a custom one), leave the app or
  lock the phone, and wait for it to finish. Tap the notification. Sous Chef
  should open back in cook mode instead of crashing.
- Try it with the app open on another screen too: the banner should appear
  with sound, and tapping it shouldn't crash.
- Tap an expiry reminder notification. It should still open the Use it up
  list (or the Pantry's Use soon section from its action).

**Custom timers**
- Everything in the 1.1.0 (5) notes below still applies: the + beside a
  step's timers, "Add a timer" on other steps, the dial and quick buttons.

## 1.1.0 (5)

What's in it: everything from 1.1.0 (4), plus custom cook timers.

### What to Test

**Custom timers in cook mode (new)**
- Start cooking a recipe. On a step that mentions a time, there's a small +
  next to the "Start … timer" button. On a step without a time, there's an
  "Add a timer" button instead.
- Tap it to open the timer dial. Drag the knob around the ring to set the
  time: one full turn is an hour, and you can keep turning past it. You should
  feel a light tick for each minute.
- Try the +30s, +1m, +5m and +15m buttons and the reset button.
- Give a timer a name, like "Rice", and start it. It should count down on the
  step, in the strip at the top, on the Lock Screen and in the Dynamic Island,
  and ring when it's done.
- Start a custom timer with the same length as the step's own timer. The
  step's "Start … timer" button should still be available.

**Still worth checking**
- The step's own timers, meal planning, expiry reminders and widgets should
  work as in 1.1.0 (4).

## 1.1.0 (4)

What's in it: everything from 1.1.0 (3), plus the security update and Finish
button shipping as 1.0.3. It protects your Sous Chef server sign-in and makes
recipe imports safer.

### What to Test

**Server connection (if you use a Sous Chef server)**
- Connect to your server and sync. Recipes, pantry, shopping list and meal
  plan should sync as before, and recipe photos you added should still appear.
- Recipes whose photo comes from another website should still show that photo.
- Connecting to a plain http:// address outside your home network, including
  an IPv6 address, should ask "Connect without encryption?" first. Home
  network addresses such as 192.168.x.x, .local names and tailnet names
  should connect without asking.
- If you already used a public http:// address, you should stay connected.

**Recipe imports**
- Import a few recipes from websites and from the share sheet. Titles,
  ingredients, steps and photos should come through as before.
- A link to a huge page or photo shouldn't freeze or close the app. Oversized
  photos are skipped, and the recipe still imports when the page has one.

**Cooking**
- Cook any recipe through to the last page and update the pantry. The Close
  button is gone; the "Finish" label at the bottom becomes a big button that
  ends cooking. Planned meals should still be marked cooked.

**Settings**
- Tap Version at the bottom of Settings. It should switch between "1.1.0" and
  "1.1.0 (4)".

**Still worth checking**
- Widgets, meal planning and expiry reminders should work as in 1.1.0 (3).

## 1.1.0 (3)

What's in it: everything from 1.1.0 (2), plus the fixes shipping in the App
Store as 1.0.2.

### What to Test

**Community recipes**
- Open Homemade Taco Seasoning and Oven-Baked Baby Back Ribs in the community.
  Drag sideways anywhere on the page; it shouldn't move left or right at all.
- Photos should still fill their frames, cropped, with no stretching, on
  recipe pages, cards and meal plan rows.

**Cooking**
- Start cooking any recipe. The small label above the ingredients title should
  say "Ingredients", not "Mise en place".

**Settings**
- Tap Version at the bottom of Settings. It should switch between "1.1.0" and
  "1.1.0 (3)". Tap again to switch back.

**Still worth checking from 1.1.0 (2)**
- Reordering recipe steps, three or more cook timers in the Dynamic Island,
  meal planning, expiry reminders and widgets (see the notes below).

## 1.1.0 (2)

What's in it: everything from 1.1.0 (1), plus reordering recipe steps, room
for three or more cook timers in the Dynamic Island, and the Mac sidebar and
fixes from 1.0.1 (6).

### What to Test

**Reordering recipe steps (new)**
- Edit a recipe with two or more steps. Tap Reorder next to the Steps heading.
  The steps should show as numbered rows with drag handles, and ingredients
  shouldn't be movable meanwhile.
- Drag a step to a new place, tap Done, then Save. Open the recipe and start
  cooking: the steps should be in the new order.
- Try it while creating a new recipe too. Reorder shouldn't appear until there
  are two steps.

**Cook timers**
- Start three or more timers while cooking, then lock the phone. The expanded
  Dynamic Island should fit all of them.

**Still worth checking from 1.1.0 (1)**
- Meal planning, expiry reminders, widgets and Lock Screen timers (see the
  1.1.0 (1) notes below).
- On a Mac, the app should open with a sidebar, and changing a recipe photo
  should still work.

## 1.1.0 (1)

What's in it: weekly meal planning, expiry reminders with a "Use it up" list,
Home Screen and Lock Screen widgets (including Tonight's Meal), and cook timers
on the Lock Screen and in the Dynamic Island.

### What to Test

**Cook timers outside the app (new)**
- Start cooking a recipe and start a timer from a step. The first time, allow
  notifications and Live Activities.
- Lock the phone or go to the Home Screen. The timer should count down on the
  Lock Screen and in the Dynamic Island, with the recipe name and step.
- Start a second timer. The one that finishes first should be shown in the
  Dynamic Island, and both should be listed on the Lock Screen.
- Let a timer finish with the phone locked. You should hear an alert and see
  "Step … timer is done". Let one finish with Sous Chef open on another screen:
  it should show a banner with sound too.
- Remove a timer in cook mode, or close cook mode. Its alert shouldn't go off,
  and the Lock Screen timer should update or disappear.

**Meal planning (new)**
- In Cook, open "This week's plan" and plan a recipe for tonight's dinner with
  a different number of servings. Cook it from the plan: the pantry should go
  down by the scaled amounts, and the meal should show as cooked.
- Try "Add week's shortages to list" twice. The second time nothing should be
  added again.

**Expiry reminders (new)**
- In Settings, pick an "expiring soon" window and turn on the daily reminder.
  On a day something expires you should get one reminder at the chosen time.
  Tapping it should open Cook's "Use it up" list; "Show in Pantry" should open
  the Pantry's "Use soon" section.

**Widgets (new)**
- Add the Tonight's Meal, Use Soon and Shopping List widgets to the Home
  Screen, and to the Lock Screen. Check they show what's in the app, and that
  they change after you edit your pantry, shopping list or meal plan.
- Tonight's Meal should show tonight's planned recipe, its servings and
  "Ready" or "Missing …". With nothing planned it should say "Nothing planned".
  After you cook the meal it should move on or go empty.
- Use Soon should list the same items as the Pantry's "Use soon" section, and
  follow the window you set in Settings.
- Tap each widget. Tonight's Meal should open the week plan (the medium size's
  "Recipe" button opens the recipe), Use Soon the Pantry's "Use soon" section,
  Shopping List the Shopping tab.
- Add an item with "Add to my Sous Chef shopping list" and check the Shopping
  List widget updates.

**Mac**
- On a Mac, cook timers should still work in the app and alert you when they
  finish.

## 1.0.1 (6)

What's in it: the App Store release candidate for 1.0.1. Adds a Mac sidebar and
fixes, plus small polish across cooking, shopping and recipe import.

### What to Test

**Cooking**
- Start cooking any recipe. The ingredients page title should count what's
  left ("Gather 5 ingredients", then "3 more to gather") and say "Ready to
  cook" once everything is checked off.
- On the Cook tab, the label above "You can cook…" should say "This morning",
  "This afternoon" or "Tonight" depending on the time.

**Putting shopping away**
- Check off a few shopping items and tap to put them away. Each item should
  show its name, amount and unit on one row. Change a unit from the menu and
  confirm it's saved in the pantry.

**Recipe import**
- Paste a link that isn't a recipe (for example a news article). After the
  error, the bottom button should say Cancel. Edit the link and it should go
  back to Import.

**Mac**
- On a Mac, the app should open without crashing, show a sidebar, and wait for
  your iCloud choice before syncing.

**Still worth checking**
- Share a recipe from Safari to Sous Chef and tap Open Sous Chef.

## 1.0.1 (5)

What's in it: builds 3 to 5 add saving recipes from other apps.

### What to Test

**Save recipes from Safari and other apps (new)**
1. Open a recipe page in Safari, such as one from Allrecipes, BBC Good Food or
   a food blog.
2. Tap Share, then Sous Chef. If Sous Chef isn't in the row of apps, scroll to
   the end, tap More, and turn it on.
3. The sheet should stay open and say "One more step". Tap **Open Sous Chef**.
4. Sous Chef should open straight into the new recipe with the title, photo,
   ingredients and steps filled in. Check them, then tap Save.

Please also try:
- Tapping **Later** instead, then opening Sous Chef yourself. The recipe
  should still be waiting for review.
- Sharing two or three recipes before opening the app. Each should come up for
  review, one after another.
- Sharing a page you've already saved. Sous Chef should open the saved recipe
  instead of importing a copy.
- Sharing recipe text, for example from Notes or Messages.
- Sharing from apps other than Safari, such as Chrome, Pinterest or Instagram.

Tell us if Open Sous Chef doesn't open the app, if a recipe comes in with
missing or wrong ingredients, or if a site doesn't work at all. Include the
link.

**Siri and Shortcuts**
- In the Shortcuts app, Sous Chef now has **Save Recipe from Link** and **Save
  Recipe from Text** actions.
- "Save this recipe to Sous Chef" is a new Siri phrase. It works in Shortcuts;
  Siri often can't pass it a link yet, so the Share sheet is the reliable way.
- "Start cooking [recipe] in Sous Chef" is no longer a Siri phrase. Start
  Cooking is still in the Shortcuts app.
