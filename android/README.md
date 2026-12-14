# Sous Chef for Android

An early native Kotlin and Jetpack Compose build for Android 8.0 and later.
The app starts with an empty local kitchen. It needs no account to use Pantry,
Recipes, Cook and Shopping. The default kitchen stays on the device.
Uninstalling deletes the local kitchen.

- First launch explains local storage and offers notifications. Existing
  kitchens skip setup. Use **Settings → Welcome tour** to replay it.
  Existing users see **What’s new** once when a major or minor update
  includes highlights. Replay them under **Settings → What’s new**.
  The five tabs move to a side rail on larger screens. When labels
  won’t fit, the icons keep their screen reader names. The Shopping
  badge counts outstanding purchases. At large text sizes it shows a
  dot and the count remains available to screen readers.
- Use **+** in the header to add food or a recipe. On phones, tap a
  Pantry, Fridge or Freezer tile to filter by location. Tap it again
  to clear the filter. New food starts in the selected location.
  The tiles stack when the text needs more room. A screen reader’s
  actions menu lets you use or add stock, copy food to Shopping and
  delete a food or grocery without swiping.
- **Settings → Sync and Storage** shows the active kitchen, sync controls
  and [recipe backup](#recipe-backup). In a connected kitchen you can
  check how many records are new, edited or deleted on this phone. If a
  reply was lost, the screen asks you to verify the last update even
  after an undo. Use **Refresh from server** for a companion kitchen or
  **Sync with iCloud** for an enabled iCloud kitchen. iCloud sync can
  also send other pending edits. **Household** and **Companion server**
  remain available directly from Settings. Back returns to the section
  where you opened them. You can also open **Companion server** from
  **Intelligence and Lookups** and return there with Back.
- In an enabled iCloud kitchen, tap the refresh icon in the header or
  pull down in Pantry, Recipes or Shopping. **Household sync** shows
  the last confirmed sync on this phone and pending changes. **Verify
  sync** means a previous upload might have arrived even if you undid
  the edit. Only **Sync with iCloud** starts the Chrome connection.
  **Close** returns to the kitchen. Use **Cancel sync** to stop an active
  transfer. If a purchase needs a decision, tap **Review purchase** first.
- **Settings → Undo deletions** offers two independent options, both off
  by default. Turn on **Undo button after deleting** for a five-second
  action after deleting food, groceries, a recipe or a planned meal.
  Android accessibility settings may extend this time. **Shake to undo**
  asks for confirmation before bringing back the most recent deletion.
  Shake again after restoring to work back through earlier deletions.
  Switching kitchens or ending the app process clears this history.
- **Settings → Notifications** shows whether Android allows finished
  timer alerts, live countdowns and expiry notifications. Tap **Allow
  notifications** or **App notifications** to review access. This leaves
  the daily reminder switch alone. After first use, tap a category to
  open its Android settings. You can keep a running countdown visible
  with finished alerts off, or turn off countdowns and keep alerts.
  Android controls the sound and lock screen visibility.
- **Settings → Notifications → Lock screen countdown** is off by default.
  Turn it on to let Android show the next cooking timer’s remaining time
  and finish time when it hides private notification details. Anyone who
  can see that preview can see the timing. The preview omits recipe and
  timer names. It doesn’t change Android’s notification settings. If your
  phone shows full notifications, it can still show names. If it hides
  all notifications, the clock can stay hidden too.
- On Android 16, **Settings → Notifications → Status bar countdown** is
  off by default. Turn it on to ask Android to show the next cooking timer
  as a Live Update in the status bar. The notification lists finish times
  for other timers. If Android doesn’t allow Live Updates for Sous Chef,
  the regular countdown stays in the notification shade. Finished alerts
  and the lock screen countdown never appear in the status bar.
- If **Exact alarms** is off, tap that row to review access. Timers still
  count down in the app. Android may deliver background alerts late.
- In **Settings → Notifications**, choose the reminder time and how many
  days ahead to look. The same window applies to Pantry and Cook. The
  daily reminder is optional. It includes items through the day after
  expiry. Tap the reminder to open **Cook → Use it up** and find recipes
  for those foods. Expand it and tap **Show in Pantry** for **Use soon**.
  That list also includes older items you can mark used or thrown away.
  Android may delay delivery. If the app opens before a delayed alert
  arrives, it checks that day’s stock again and reminds you at most once.
  If the kitchen is temporarily unavailable, the app retries automatically.
  Switching kitchens clears the previous kitchen’s reminder.
- In a companion kitchen, [Community through your server](#community-through-your-server)
  uses the account linked on that server. The following steps cover the
  direct connection available in all kitchens.
- In **Community**, review the guidelines for the selected service. Choose
  **Browse without an account** for guest access. Switch between New,
  Trending and Top or filter by tag or cook. Search runs after a 450 ms
  pause or when you tap Search. Clear the search to restore your filters.
  Pull down to refresh. Long-press another cook’s card to report or hide
  the recipe or block the cook.
- To open a shared Sous Chef recipe, use **Share → Sous Chef** on a
  `https://souschefkitchen.app/r/…` link. Finish any open kitchen draft
  and review the Community guidelines if prompted. **Save recipe** keeps
  a private copy you can open offline. **Share link** sends the link to
  the published version. Anyone with an unlisted link can open it.
  Branded links use the direct Sous Chef Community, even in a companion
  kitchen. A custom Community address must be cleared first. Tapping a
  link in another app may open the browser until Android verifies the site.
- Choose **From your pantry** to rank up to 100 recent recipes by the
  fraction of ingredients on hand. Ties favor more ingredients on hand.
  Direct browsing checks names locally, ignoring empty stock and items
  on the shopping list. Changing stock reorders loaded recipes offline.
  Check quantities and units before cooking.
- Tap a card for ingredients, missing items, steps and tips. **Save recipe**
  creates an editable copy in the selected kitchen. **Open saved copy** preserves any
  changes. Open the copy from **Recipes** when offline.
  After saving, Android sends the public recipe ID and an installation
  identifier hashed separately for each service to count saves. This
  request omits your account token. A failed request leaves your copy intact.
- When Community opens or the app resumes, Android checks saved recipe IDs
  for updates in batches of up to 100. Successful checks are limited to
  once every 15 minutes per active kitchen and service. Use **Community →
  Recipe updates → Check for updates** to refresh manually.
- Open the update banner or your saved recipe. **Not now** skips just that
  version. **Update → Replace my copy** replaces edits to the listed fields,
  including ingredients and steps. Your notes, nutrition, favorite, cooking
  history and meal links stay. Finish cooking the recipe before updating it.
- **Settings → Community → Safety** includes the Community guidelines,
  an email link for the Sous Chef team and **Blocked cooks and hidden
  recipes**. Choose **Unblock** or **Unhide** to undo a filter for this
  service on this device. An email link opens a draft for you to review.
- **Settings → Community** accepts a custom public HTTPS service. Clear the address to restore the default.
  Requests include searches and public content identifiers. Photos can
  load from a separate public image host. Pantry matching runs locally.
  Sign out before switching services.
- Android filters Community listings, recipe details and tips using the
  same whole-word list as iOS. It checks up to five feed pages at a time
  when everything is hidden or duplicated. Tap **Load more** to continue.
  A filtered update leaves the saved version in your kitchen intact.
- To flag a recipe or tip by another cook, open the recipe and choose
  **Report recipe** or **Report tip**. Choose a reason, add up to 500
  characters if helpful, then tap **Send**. A guest report uses a
  service-specific identifier separate from the one used for save counts.
  Signed-in reports use the active Community session. An unsuccessful
  send can be retried while the form stays open.
- A confirmed report hides the recipe or tip on this device. If the service
  says reporting is unsupported, the app hides the item and offers a draft
  you can review and email yourself. Opening a draft doesn’t confirm delivery.
  Showing a hidden recipe again leaves the report with the moderators.
  **Block cook** asks for confirmation before hiding their recipes and tips.
- **Community → Sign in → Sign in with Apple** opens Chrome on
  [configured services](../docs/COMMUNITY.md#sign-in-with-apple-on-android).
  Use the same Apple Account and Community service as on your iPhone to
  reach your public profile and **My shared recipes**. Signing in to
  Community leaves the private kitchen and iCloud connection unchanged.
  Restart sign-in if you close the app or the browser return expires.
- **Community → Sign in** also accepts a Community email and password.
  You can create a profile, request a password reset link, edit your
  public name and bio, or delete your Community account. Check the
  service address before entering credentials. Sign-in requires the
  standard paired Convex site and cloud addresses. An email account
  and an Apple account with the same address remain separate.
- Tap a cook’s name on a recipe or tip to see their profile, public
  recipes and counts. Use the profile menu to block that cook. **Unblock**
  is available on the blocked profile and in Community settings. Back
  returns to the recipe and your previous search or filters.
- Tap the heart on a card or recipe, **Follow** on a profile or recipe,
  or **I made this** on another cook’s recipe. Guests can cancel and
  keep browsing. Direct mode offers Community sign-in. Companion mode
  explains how to connect on your kitchen server. After connecting,
  tap the action again to confirm your choice.
- Likes and follows update immediately. If a request fails, the previous
  state returns. Refresh before retrying if the connection was interrupted.
  See recipes from the cooks you follow in **Following**.
  Open another cook’s recipe and tap **I made this** to post one to five
  stars and an optional public tip. Tap a star, use the left and right
  arrow keys, or adjust **Your rating** with a screen reader. When you
  paste a long tip, the app keeps as much as fits in the 280-character
  limit. Review the text before posting. You can edit or remove your
  rating and tip from the same page.
  These actions require a connection. The app never queues posts offline.
  Deleting a Community account also deletes its shared recipes and social
  activity. Your private kitchen and saved copies stay on the device.
- Open **Recipe actions → Publish to community** on a saved recipe,
  or long-press its card and choose **Publish to community**.
  Review the guidelines and the account shown. **Public** puts a recipe in
  the feed. **Unlisted** lets anyone with its link open and save it. Review
  the photo and source URL before sharing. Each can be turned off. The
  ingredients include their preparation notes. Private recipe notes, pantry
  links, nutrition and cooking history stay in the kitchen.
- Open the same form to update a publication. Changes in the kitchen are
  never published automatically. **Community → My profile → My shared
  recipes** shows public and unlisted recipes, moderation status and links
  when the service provides them. **Unpublish** disables the public link
  and leaves saved copies intact. Deleting a recipe locally leaves its
  publication online until you unpublish it.
- Add, edit, search and remove pantry items. Choose a storage location or
  accept the suggestion from the same food vocabulary as iOS and the web.
  Tap a row to edit brand, category, barcode, notes or expiry. Open its
  menu to change the quantity or copy it to Shopping. Empty items remain
  available to refill. When dated food runs out, the monthly tally counts
  it as used or asks what happened if it was past its date.
- Type at least two characters in a new food name to see up to four
  matching names from this kitchen. The editor remembers **Refill** for
  each batch while you edit. Use **−** and **+** to step by one, including
  from a fraction. Check the caption below **Store in** to see why that
  location was suggested. Picking a location overrides the suggestion.
  When topping up a batch that’s still in stock, only a manual location
  change moves it.
- If the household changes an open batch, **Save** keeps independent edits
  and asks you to choose between overlapping changes. An amount stays with
  its unit. When marking a batch out or refilling an empty one, review the
  amount and date together. A changed name, stock status, barcode, package
  details, nutrition or photo requires **Reload item**. Confirm before
  discarding the draft. A removed batch stays removed.
- In an empty pantry, tap **Add an item** or **Scan a barcode**. With a
  left-to-right layout, swipe a row partway right to choose **Use** or
  **Add**. Swipe partway left for **To list** and **Delete**. Directions
  reverse for right-to-left layouts. Tap the item or press Back to close.
  A full swipe uses one step, refills an empty item or requests deletion.
  Past-date food still in stock asks what happened and stays as Out.
- **To list** uses the food name just like typing it in Shopping. To
  carry over the amount and notes, long press and choose **Copy to
  shopping list**. Long press, the row menu and accessibility actions
  also work when the pantry shows two items side by side.
- Tap the barcode icon in **Pantry** or choose **Scan barcode → Live
  camera** in a food draft. Use **Scan offline** to keep the code on the
  device. With online lookups turned off the button says **Start camera**.
  Center one package in the preview. Tap to focus or pinch to zoom.
  A green line briefly marks the barcode while the scanner checks it.
  A second matching reading opens the food editor. Review before tapping
  **Save**.
- **Scan & look up** sends the detected digits to Open Food Facts and
  may load the matching package preview. Camera frames stay on the phone.
  **Look up** does the same search for typed digits or a photo scan.
  On a failed lookup, a known code reuses the newest matching pantry
  entry. For unfamiliar products, try **Scan the label** or **Add by hand**.
  The scanner never adds stock automatically.
- In a new food draft, type a known barcode and tap **Use saved details**
  to reuse that kitchen’s latest match offline. Typing alone leaves the
  fields blank or as you entered them. You can keep your own quantity and
  unit, even if you changed them back to one each. Check the suggested
  refill before saving. An equivalent UPC-A and a 13-digit code with an
  extra leading zero match the same package.
- Camera access is optional. The app requests it when you choose a live
  scan or take a photo. You can always type the digits, use **Scan from
  photo → Choose photo**, or enter the food yourself.
- When reviewing a product, verify the details against the package.
  Check the brand, ingredients, allergens and amounts.
  Choose a count or weight and use **+** or **−** for multiple packages.
  Turn off **Open Food Facts lookups** in **Settings → Intelligence and Lookups** to hide the online action.
- **Scan label** reads up to four English package photos offline. A longer
  label draft from an older build can still be read or trimmed. Review up
  to 6,000 characters of text. Correcting the text refreshes suggestions.
  A ready Gemini Nano model can identify the printed brand, name and aisle.
  Without it the first line suggests the name. Both paths can read explicit
  net contents, storage instructions and nutrient rows with a serving size.
  Check the calculated values per 100 g or 100 ml and uncheck nutrition to
  skip it. **Use text only** skips the suggestions while the reader is busy.
  **Use label** fills missing details and copies up to 1,000 characters into
  empty notes. Existing amounts, chosen locations and notes take priority.
  The scan stays with this batch. Editing nutrition manually shares the
  change across matching food names. Save the food separately.
  Debug builds offer **Use test label**, **Use test barcode** and
  **Use test camera frames** for testing without personal images.
- Open **Nutrition per 100 g** or **Nutrition per 100 ml** to edit values
  shared by batches with the same food name. Recipe details use stated
  calories and macros when available. Otherwise, they estimate per-serving
  values from matching pantry labels, including foods that have run out.
  Volume conversions assume water density. Tap **What wasn’t counted?**
  for missing matches, amounts, labels or units that can't be converted.
- Choose **Sort & dates** to sort by name, expiry or date added. Choose a
  window of 1, 2, 3, 5 or 7 days for **Use soon** and **Use it up**.
  The default is three days. **Use soon** appears above the storage
  sections, with the earliest dates first. Tap the count to see just
  those foods. Editing or swiping either appearance changes the same
  item. Searching hides the preview. Type a name, brand or category
  with or without accents, then narrow the results by storage location.
  Clearing the text keeps your location selected.
- On a medium-width portrait screen, **At a glance** shows stock,
  food to use soon, recipes with all ingredients and the share of dated
  food beyond the expiry window. If nothing has a date, the fourth
  tile counts undated items. Tap **See all** to open the full panel.
  Tap **to use soon** or a storage location to narrow the list.
  **Show all** clears that filter and keeps your search text.
  Leaving this layout clears **Use soon** and keeps a selected location.
- On these screens, Pantry can fit two foods side by side within a
  section. For these cells use the menu or long press
  to adjust stock, copy or delete. Swipes stay off while foods are
  paired. Larger text returns the list to a single column.
- Tap the chart beside **Pantry** to see stock by location, freshness,
  food to use soon, categories and this month’s used and discarded totals.
  Select a location to filter the pantry. Tap an expiring food to edit it.
  The freshness percentage excludes items without an expiry date.
  Orange rings show how much time remains in your chosen window. A full
  red ring means the date has passed. The panel lists up to five items.
  The full **Use soon** list includes all matching foods.
- Choose **Add photo** while editing a recipe or pantry item. Take a photo
  with a camera app or select a single image with the system picker.
  Change or remove it before saving. The debug build also offers **Use test
  image** to exercise the flow without accessing personal media.
- In **Recipes**, tap **+** and choose **New recipe** to write your own.
  Type or paste one ingredient or step per line. Tap a parsed
  ingredient to edit its amount, choose a unit or link a pantry item.
  Edit a step in place. Choose **Reorder**, drag a handle or use the
  arrows, then tap **Done**. Save includes lines still in the entry boxes.
  For more than six pantry names, use **Choose pantry item** to search
  the list. Leave **Automatic** selected to match by ingredient name.
- If another cook changed or deleted the recipe during editing,
  **Save a copy** lets you give your draft a new title. The household
  version stays as it is. Meals, timers and cooking history stay with
  the original. Cancel and discard the draft to keep just the household
  changes.
- Use the plus and minus buttons for servings and minutes or enter a
  number directly. Add tags with the keyboard or plus button. Commas
  separate new tags. Tap a saved tag in the editor to remove it.
- Tap the magnifying glass in **Recipes** to search names, ingredients
  and tags offline. For example, typing `creme` finds *Crème brûlée*.
  Combine a search with **Favorites**, **Ready to cook** or a tag.
  Opening a recipe and going back keeps the search, filter and position.
  Change the search or filter to see the first match. Tap the selected
  filter again or choose **All** to remove it.
- A pink heart marks a favorite. Tap it to remove the favorite, or
  open any recipe to change its favorite status, scale portions and
  share recipe text.
- Tap the chart beside **Recipes** to find recipes that use expiring food,
  take up to 20 minutes, or are missing just one or two ingredients.
  **Popular** ranks planned and cooked recipes over the last 7 or 30 days
  and includes the coming week’s plan. Tap a ranked title to open it.
  Tap a metric to filter the library, then tap the selected chip to clear it.
  **Newly added** shows the last 30 days. Tap a tag to filter the book.
  Wide screens keep the panel alongside the grid or the open recipe.
- **Ready to cook** includes recipes with every ingredient on hand.
  If a quantity needs checking, Pantry, Recipes and Cook flag it. Open
  **From your pantry** in the recipe to see why. For example, a recipe
  needs 120 g of pears and your pantry lists one pear. Enter its weight
  in Pantry to see if you have enough. Browsing never deducts stock.
- Open a recipe and tap the three dots next to the heart for **Recipe
  actions**. Choose **Edit**, **Add to Plan**, **Share**, **Publish to
  community** or **Delete recipe**. **Ask Sous Chef** appears when the
  on-device model is ready and enabled. **Share** opens Android’s chooser
  with the original recipe and quantities. Publishing opens a separate
  review. Before deleting, check the kitchen and linked meals affected.
- Look under **From your pantry** to see what you have. Use the portion
  buttons by **Ingredients** to recalculate amounts and shortages. A cart
  marks what you need. If you have some, the row shows the amount still
  missing. **Add missing to shopping** updates the list without using stock.
  The original recipe keeps its serving count. Tap a linked source to
  open it in another app.
- **Start cooking** stays in reach while you scroll. **Resume cooking**
  returns to the saved portions, checkmarks and step. When a household
  edit arrives, a paused cook follows a reordered step and uses the new
  planned servings. If the meal was removed or already marked cooked,
  **Finish** closes the cook without changing stock. On wider screens
  the chart sits beside the list. Use **Expand recipe** to read the
  summary and instructions in separate panes. A horizontal fold can
  place the ingredients and steps below the summary.
- Long press a recipe card to favorite it, add missing ingredients or
  delete it. Deleting a recipe removes its meals from the plan too.
  Undo brings back the recipe and meals without restarting cooking timers.
- In **Recipes**, tap **+**, then **Paste recipe text** for text or
  schema.org JSON, or **Import from a link** for a public recipe page.
  Android also accepts
  shared text and links from other apps. Tap **Review recipe** or **Import
  from link**, edit the result and choose **Save**. Choose **Cancel** and
  **Discard recipe** to return to the original input, or **Keep editing**
  to stay with the draft. Dismiss removes that shared input.
  Pending shares stay in the kitchen that received them on this device.
  Finish your current edit or close Settings to review them. Sharing a
  page you already saved opens that recipe offline. Tracking links to
  the same page count once. To make a new copy, paste the link into
  **Import from a link** yourself.
- Text imports work offline. Structured recipe JSON has priority.
  When **Use Gemini Nano** is enabled and ready, the app can organize
  plain text, web recipe sections and scanned pages into ingredient and
  instruction lines. The model selects lines from the text. The app reads
  the original amounts. The built-in parser handles longer recipes and
  unrecognized responses. No extraction request goes to your server.
  Link import contacts the recipe site and
  may download a photo. It uses HTTPS on the standard port, upgrades HTTP
  links and skips private network destinations. For a sign-in page or a
  site without readable recipe data, copy the text and paste it instead.
- Choose **Recipes → + → Scan a recipe** to photograph or select up to
  six English recipe pages. If camera permission is already granted, an
  empty cookbook or label scanner opens the available camera once.
  Dismiss the camera to choose **Photos**. The picker requests the
  remaining slots and your selection order. Android’s
  [document picker fallback](https://developer.android.com/training/data-storage/shared/photo-picker)
  can ignore the limit. Check the page numbers, use the arrows to reorder
  and remove any unwanted images. A damaged page can be selected again
  without losing readable pages. Tap **Read recipe** and check quantities,
  units and step order before saving. Cancel in review to change the pages.
  Debug builds include **Use test page** for a two-page sample that
  needs no personal photos.
- In **Cook**, choose **All recipes** for readiness or **Use it up** to
  prioritize the most expiring food, then the earliest date. Each suggestion
  shows up to three dated ingredients. Swipe partway right for **Cook**
  or **Resume**. Swipe partway left on a recipe with shortages for
  **Add to list**. Tap the button or use a full swipe in the same
  direction. Tap the recipe summary or press Back to close the actions.
  The app tops up open groceries linked to that recipe and leaves
  manual entries and checked purchases alone. You can also choose these
  actions from your screen reader’s actions menu. The time of day and
  planned meal can change while Cook stays open. A planned dinner has
  priority, followed by the next uncooked meal today.
- When a different recipe or planned meal would replace a paused cook,
  check which dish and how many running timers you’ll stop. Choose
  **Keep cooking** to save your place or **Stop and switch** to start
  the new dish. If the meal changes while you decide, check the revised
  portions before starting. A pending server cook must be checked before
  you can switch dishes or attach it to another meal.
- Check off ingredients, close and resume a recipe, then review stock
  changes before marking it cooked. A session with progress
  stays available for 12 hours after the last change or timer deadline,
  whichever comes later. Swipe between steps or use the arrows on
  either side of the step number. At larger text sizes, tap **Next** to
  advance. The top close button sets the cook aside. To clear it and stop
  its timers, choose **Cooking options → End cooking** and confirm. Tap
  **Update my pantry** once to deduct stock. The review shows how much
  you’ll use and what will remain. You can add missing ingredients to
  shopping. **Check by hand** lists amounts the app couldn’t match.
  **Finish** ends the session and any timers. **Finish without updating**
  leaves stock unchanged.
- For planned meals, check the date, slot and notes on the finish screen.
  If your kitchen changes before the offline update, Sous Chef refreshes
  the preview. Check the new amounts before tapping **Update my pantry**
  again. Deleting a planned meal keeps any active timers running, but
  prevents the paused cook from deducting stock. Use **Undo** to restore
  the plan, or finish without updating.
- In the iCloud test kitchen, cooking with the last 100 g of rice removes
  it from this device. If someone added 250 g to the same lot while you
  were offline, the next sync keeps the 250 g and its new use-by date.
  Deleting the pantry entry yourself still removes the entire lot.
- Tap a time in a recipe step to start a countdown. It appears in the
  step and in the timer strip. If someone moves that step, the timer
  follows it. Changing the time in the instructions leaves the original
  countdown running. Look for **Earlier** in that step. Start the new
  timer separately if you need both. Timers with the same name show
  their lengths in the strip, on the board and in notifications.
  Removing the step leaves its timer in the strip.
- Use **+** or **Add a custom timer** to name a timer and set its length. A full
  turn adds an hour. The dial starts at five minutes and supports up
  to twelve hours. **Clear** resets the dial and the shortcuts add seconds
  or minutes. The dial reads out the duration in words. At larger text
  sizes the duration moves below the dial. On **Timer length**, use
  **Add one minute** or **Subtract one minute** with a screen reader.
  Names can include up to 40 characters, including emoji. Closing Cook
  keeps timers going. Tap the bar above the tabs to resume or stop the
  session. The bar shows the next countdown and the number finished.
  Screen readers get the next timer’s name and remaining time in words.
- While Sous Chef stays open with Cook paused, a timer that finishes
  when notifications or the finished timer channel are off shows a
  banner above the keyboard. **Open Cook** returns to the saved step.
  Dismiss the banner to keep editing. Timers that finish together share
  a banner and stay marked **Done** in Cook.
- For alerts outside Sous Chef, use **Enable alerts** in Cook. Without
  notification permission, keep Sous Chef open. Android may delay
  background delivery without **Exact alarms** access. If you turn this
  access off during cooking, an inexact backup can still alert you late.
  Only the active kitchen shows countdowns and finished alerts. Switching
  kitchens clears the old alerts and keeps the timers with the original
  kitchen on this device. When you restore notification access, timers
  that finished while alerts were off stay marked **Done** in Cook.
  Timers still running can alert at their deadlines.
  If the app temporarily cannot read a saved timer, it retries for up
  to ten minutes after the deadline. Check the timer in Cook if an alert
  is late.
- Expand the cooking notification to see the recipe, the next timer and
  its finish time. Other running timers appear first, then finished ones
  marked **Done**. Tap the notification to return to Cook. On a finished
  alert, look for the original finish time even if Android delivered the
  alert late. **Open** returns to the recipe. **Stop** silences that alert and
  keeps its timer in Cook. Other timers continue.
- **Settings → Notifications → Repeat timer sound** is off by default.
  Turn it on to request a repeating alert for up to five minutes. Android
  may silence it when you open notifications. Alerts delivered more than
  a minute late use the regular sound. Notification and Do Not Disturb
  settings still apply. See [Android’s sound behavior](https://developer.android.com/reference/android/app/Notification#FLAG_INSISTENT).
- Open **Cook → This week’s plan**, follow `souschef://plan` or tap
  **Recipe actions → Add to Plan** on a recipe. Choose a day,
  meal slot and portions. In the list, use **Plan a meal** or **Add another
  meal** under a date. Find a recipe with or without accents. **Edit meal**
  lets you type servings or use the plus and minus buttons. Cook a planned
  meal to deduct its scaled ingredients. Mark a meal cooked in the
  editor to leave stock unchanged. Swipe a planned meal partway right
  for **Cook** or left for **Remove**. Check the slot and servings before
  tapping. A full swipe acts immediately. Long press to change its meal
  slot, adjust portions or mark it cooked without using stock.
- When editing a meal, choosing **Save and mark cooked without using stock**
  also saves your notes and portions. If another cook moves the same meal,
  compare both schedules before saving. **Use household changes** and
  **Use my changes** apply to the conflicting fields. Other edits stay
  in place. **Keep editing** returns to the draft. If someone removed
  the meal, saving won’t put it back on the plan.
- **This week’s groceries** shows what all uncooked meals need beyond
  the pantry. An item can be missing from the pantry and already on your
  shopping list. Adding shortages counts checked purchases, tops up open
  items and tells you how many items were added or topped up. When units
  don’t convert, the extra amount appears alongside your note. The same
  action is available in Shopping under **At a glance**.
- Choose **Grid** for a week of breakfasts, lunches and dinners. On wide
  screens the planner appears beside Cook. Hold a recipe and drag it to a
  slot. Drag a planned meal to move it with its notes and portions. Tap an
  empty slot or day to search by recipe title, choose a slot (including
  Snack) and tap a recipe to add it. Favorites appear first. A **+1** badge
  means two meals share the slot. Tap it to manage both. Hold a single
  meal for actions or use **List → Edit meal** on phones.
- In Shopping, enter a line such as **2 cups milk** and tap **Add** or
  press **Done**. The keyboard stays open for the next item. Press
  **Done** on a blank line to dismiss it. Try **2 (14 oz) cans of beans**
  to save the size as a note. An incomplete request such as **2 cans**
  stays as typed. Tap **+** for the full editor.
  Open items are grouped by aisle and
  checked items move to the cart. Counts show as **3** instead of
  **3 each** and common fractions use symbols such as **1½**. The editor
  keeps the original quantity and unit. **Shopping actions** lets you
  share the unchecked list, select items, clear checked purchases or
  clear the list. If a grocery in a removal confirmation changes, tap
  **Back to list** and check the latest items before trying again.
  Swipe partway left on a grocery to reveal **Delete**, or all the way
  left to remove it. Back closes the action. Swipes are off while
  selecting items. With undo enabled, restoring a batch
  brings back all missing rows with their original checkmarks.
- Tap a grocery to edit it. Saving keeps another cook’s checkmark and
  changes to other fields. If you both changed the same detail, compare
  the values and choose **Use my changes** or **Use household changes**
  for the conflicting fields. **Keep editing** returns to the draft.
  A removed or stocked item stays off the list. **Reload item** asks
  before discarding your draft.
- **At a glance** shows trip progress, aisle filters, missing purchases
  for this week and recipes the list helps you cook. Open it from the
  Shopping menu on a phone. Wide screens show it alongside the list.
  Tap a row under **By aisle** to filter the unchecked groceries.
  Your cart stays visible. Tap the aisle again or choose **Show all**
  to clear the filter. Returning from two panes to one also clears it.
- **This week’s meals** includes uncooked meals even if a recipe is
  unavailable. You can still add missing groceries for the other meals.
  Open **Review amounts** to see which quantities need checking.
  Under **This list unlocks**, **Check amounts** means a recipe may
  still need a measurement, such as the weight of fruit bought by count.
- Add purchases with quantities and storage locations. Check off the ones
  you bought, then tap **Put away** above the list, use the action at the
  bottom of the cart or choose **Shopping actions → Put purchases away**.
  Review amounts, units, locations and dates, then tap **Add to pantry**. The unit arrow lists common measures.
  You can also type a custom unit. Tap **Add expiry date** to choose a
  shortcut or open the calendar. **Clear** removes the date.
- If a change arrives while you’re putting purchases away, tap **Review
  changes**. Your edits stay on unchanged items. Check the new amounts on
  updated items before saving. If nobody has anything checked, tap **Back
  to list**. The app moves all confirmed items in one SQLite transaction,
  refilling the newest matching empty entry first. Other purchases become
  separate lots. Unchecked rows stay on the list.
- If someone changes a grocery in your iCloud or companion server kitchen
  after you put it away offline, open **Review purchase**. Compare the
  updated request with your pantry stock. Choose **Keep on shopping list**
  to restore the household entry on this phone. Choose **Remove as
  purchased** only if your purchase covers the updated request. Both
  choices keep your pantry stock.
  Confirm and sync again, or let automatic server sync resume. A new
  change detected before removal brings the request back for review.
- If a shared grocery disappeared while you were offline, tap **Review
  purchase** at the top of the screen or go to **Settings → Sync and
  Storage**. Check the amount remaining on this phone. Choose **Use
  household stock** if you both put away the same purchase. Confirming
  discards the local batch and its unsynced edits. Choose **Keep as
  another purchase** if you bought extra or the other cook only cleared
  the list. Confirm each choice, then sync again. Cancel leaves the
  decision for later.
- The debug build can open a separate test household through Chrome and
  CloudKit JS. Edits persist offline. A manual foreground connection syncs
  the development zone. Production iCloud access remains unavailable.

See [Android parity](../docs/ANDROID_PARITY.md) for test coverage and outstanding features.

## On-device grocery suggestions

Open **Settings → Intelligence and Lookups** to check **Use Gemini Nano**.
On a supported phone with a ready model, this switch starts on. Turn it off
to keep using the built-in rules alone. **Download model** is a separate
choice. Use Wi-Fi and allow room for the download. **Stop waiting** returns
to the current status. Android may continue preparing the model. **Check
again** refreshes the status without requesting another download.
Android manages the
model through [AICore](https://developers.google.com/ml-kit/genai).
If the model is busy or unavailable, normal editing and offline rules
still work. These two features pass only food names to the device model.
They never fall back to a provider on your companion server.

- Under **Shopping → ⋮ → Sort into aisles**, review the changes and
  uncheck any you want to skip. **Apply** updates only those open
  groceries. The model considers the first 80 open items and applies
  the same suggestion to matching names. When the model cannot help,
  the built-in rules suggest changes only for empty or Other categories.
  If a selected grocery changes while you review, reopen the action.
- For a new pantry item, the app can suggest a location after a brief
  pause in typing. Your own choice, a filter, scanned product, refill
  or known storage rule takes precedence. You can save without waiting.

## Recipe backup

Under **Settings → Sync and Storage**, check the name of your kitchen.
**Export recipes** prepares a snapshot, then opens the Android file picker.
Later edits stay out of the snapshot. Choose a private
location for `sous-chef-recipes-YYYY-MM-DD.json`. The unencrypted JSON
includes notes, links, ingredients, instructions, tags, nutrition and
available photos. Use local storage to work offline. A cloud file
provider may upload the file to its own service. The app needs access
only to the file you choose.

**Share backup** opens the Android share sheet after you confirm the
kitchen and recipe count. Anyone who gets the file can read the notes
and photos. A receiving app gets read access to one temporary file.
Sous Chef stops accepting new reads after an hour. The receiving app
can keep its own copy. Dismiss the sheet to leave without sending.

Both actions need room for a temporary copy in the app cache. Canceling
the save picker discards that copy. If Android closes the app during
export, start again and remove any incomplete file in Files.

**Import recipes** accepts Sous Chef files from Android, iOS and the
web. Check the destination, recipe count, sample titles and warnings.
Tap **Add recipes** to make new copies. Repeating an import can create
duplicates. In connected kitchens, members can see copies after sync.
An automatically syncing companion server can receive them right away.
Canceling the review leaves your kitchen alone.

- The export covers all recipes in the selected kitchen. Pantry stock,
  groceries, meal plans, favorites, cooking history, publication links,
  household access and sync settings stay out of the file.
- For larger collections, split the JSON into groups of 500 entries.
  Android reviews the first 500 entries and the first 200 ingredients
  and steps per recipe, following the iOS limits. It skips entries
  without titles. You can import a bare list or an object with a
  `recipes` list.
- Photos export as JPEGs up to 1024 pixels on the longest side and
  under 500,000 bytes. Check the completion message for omitted photos.
  Import accepts embedded JPEG, PNG, WebP and GIF images up to 750,000
  data URL characters and stores a still image. No remote images are
  requested. Very large or deeply nested files may be rejected. Try
  smaller groups if the app cannot read a backup.

### Test recipe backup on a device

With the debug app and test APK installed on an unlocked Android 10 or
later test device, run the following command with that device selected.

```sh
adb shell am instrument -w -e recipePicker true \
  -e class com.georgevina.souschef.RecipePickerDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

The test creates one temporary `Soup########.json` file in Downloads.
Each time Android Files opens, select the exact name printed in the
terminal within one minute. The test cancels the first review and
confirms the second. It checks the reopened test kitchen, then removes
its own file and database. No Apple sign-in or storage permission is
needed. The test is skipped without the `recipePicker` argument.

Use the same command with one of the following arguments in place of
`-e recipePicker true` for the other device checks.

- `-e recipeExport true` opens the save picker. Within 90 seconds save
  the test backup in Downloads with the exact name printed in the
  terminal. Select it when Files opens again. The test verifies the
  reimported recipe and photo. Remove only that exported test file
  afterward. The app cannot assume ownership of a user-selected file.
- `-e backupChooser true` opens the system share sheet with a synthetic
  recipe. Dismiss it without choosing a recipient. The test checks the
  returned screen and removes its temporary file.

### Pixel photo picker check

On an unlocked Android 13 or newer test device with the debug and
instrumentation APKs installed, run the following optional check.

```sh
adb shell am instrument -w -e photoPicker true \
  -e class com.georgevina.souschef.PhotoPickerDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

The test creates two marked JPEGs in a new `Toast########` album in
Pictures. Follow the terminal prompts within two minutes per picker.

1. Cancel the first selection.
2. Select the generated **Pixel Lemon Toast** page first and
   **Instructions** second, then confirm. Use only the marked test photos.
3. After local OCR, select the title page again as the recipe cover.
4. Cancel the replacement picker.

The test removes its original JPEGs before saving, reopens an isolated
kitchen and checks the text, photo and pending recipe. The system may
leave an empty album. No real kitchen, camera grant or Apple session
is needed.

For the pantry check, replace `-e photoPicker true` with
`-e pantryPicker true`. Choose the generated barcode image first,
then the marked **Pixel Test Oats** label from the same test album.
Product lookups and model inference are off in the isolated test
context. The check reviews the recognized text, saves one batch and
reopens it to verify the barcode, weight and nutrition.

## Companion server

Open **Settings → Companion server** to sign in to a self-hosted Sous Chef
server or create an account there. Enter its final HTTPS address, including
any port and base path. Android assumes HTTPS when you omit the scheme.
It never falls back to HTTP after an HTTPS error or follows a redirect
with your credentials. This account is separate from Community. If an
iCloud kitchen is active, return to the local kitchen first.

For a home server without HTTPS, enter the full local address, such as
`http://192.168.1.20:3000` or `http://kitchen.local:3000`. Check the
address, then choose **Use local HTTP** only on a trusted private network.
HTTP exposes the password, session, photos and kitchen data to anyone
able to monitor the connection. The warning also covers automatic sync.
Changing networks may connect you to a different machine at the same
local address. Use HTTPS when traveling or disconnect before leaving
home. Sign-in asks again after a disconnect or session expiry.

The app accepts local network names, single-label names, private IPv4,
IPv6 unique local, link-local, loopback and tailnet addresses. It checks
the resolved addresses before connecting. Public HTTP and mixed public
and private answers are rejected. Changing the scheme, port or base path
opens a different offline copy. Reconnect using your original address to
find pending edits.

Connecting downloads the selected web kitchen into a separate SQLite file.
The server, account and kitchen determine which copy opens. The local kitchen
and any iCloud cache stay separate. Returning to the same kitchen opens its
previous copy and downloads changes to fields you haven’t edited locally.
The active copy works offline after an app restart, including widgets,
cooking, timers, shopping and reminders.

If your session expires, open **Companion server** and sign in with the
original server address and email. Android reopens the kitchen you were
using on this phone, even if you selected a different kitchen on the web.
It checks any interrupted upload and keeps newer edits on the phone until
you choose **Sync now** or turn automatic sync back on. You can reconnect
while cooking is paused. If you’ve lost access, your offline copy stays
on the phone. Finish or end the paused cook before using **Disconnect**
to change accounts.

Open **Sync and Storage** or **Companion server** to check the kitchens
available to your account. This list request sends no kitchen changes.
If you’re offline, use **Retry kitchen list** when you reconnect. Choose
another kitchen under **Switch kitchen** to open its own offline copy.

Use **Refresh from server** to check membership and download pantry items,
recipes, photos, groceries, meal plans and this month’s and last month’s
pantry outcomes. Refresh also checks interrupted requests. **Disconnect**
forgets the saved session and reopens the local kitchen. Offline copies stay on the phone.
Signing back in to the same account and kitchen reopens those edits.

Use **Sync now → Send changes** to publish offline edits to the named
server kitchen. Other members will see the changes, including deletions.
With automatic sync off, Refresh leaves new edits on your phone. Sync sends changed fields and
uses relative pantry amounts when the unit is unchanged. It downloads
the latest values and confirms missing rows individually before removing
unchanged offline copies. Outcome history is append-only.

Pantry expiry dates stay on the same calendar day when the phone changes
time zones. If you change a note while offline and someone else corrects
the expiry on the server, the next sync keeps both edits.

**Sync automatically** is off until you confirm it for the selected kitchen.
Turning it on includes existing offline edits, photos and deletions. It
syncs when the kitchen becomes active and 1.5 seconds after the last edit.
You can keep editing while the network is busy. Local writes during a sync
schedule another pass. An open editor, active cook or shared recipe review
can defer the download. On connection failures the app retries while
the kitchen stays open, starting at five seconds and backing off to one
minute. Check Settings for details if the header shows **Check server sync**.

Pull down on Pantry, Recipes or Shopping to sync immediately. With automatic
sync off, pulling down only downloads. While a cook is paused, automatic
sync waits and pulling down requests a download. You can still choose
**Sync now** to send edits in that kitchen. Finish cooking before
switching server kitchens. The automatic setting is saved with
the encrypted server session for each kitchen. Switching kitchens pauses
the previous one. Disconnecting or session expiry clears the choices.

**Sync in background** needs a separate confirmation after you enable
automatic sync on an HTTPS kitchen. Existing sessions stay foreground-only.
Leaving the app requests a sync. Android also schedules a network-connected
check about every 30 minutes and may delay it. This can use mobile data.
The job uses the currently selected server kitchen and its existing encrypted
session. It checks membership before sending changes, including photos and
deletions. Paused cooks, shared recipe reviews and unresolved purchase,
amount or recipe decisions defer background sync. Check Settings after reconnecting if
changes haven’t arrived.

Turn off **Sync in background** to keep automatic sync while the app is
open. Turning off automatic sync also removes background consent for that
kitchen. Local HTTP servers continue to sync only in the foreground.
Local kitchens and iCloud households never use these jobs.

Two-way sync requires the server with `companion:capabilities` version 1.
Older servers still support downloads. Configure `APP_URL` with the origin
used by the phone so photo uploads pass the web server’s origin check.
A failed sync can leave an unattached image on the server. If the connection
drops, open the same kitchen and refresh or sync again. A saved receipt
determines whether the prior changes went through. Refresh can resolve an
earlier request without sending later edits.

Large uploads run in batches of up to 200 records and about 950 KB of
change data each, excluding photos. Other members can see earlier batches
even if a later one fails. Retry sync to confirm the outstanding request
and send the remaining edits. For a long plan, Android sends a new recipe
before or with its meals and groceries. It deletes affected meals before
or with their recipe. A cook or a purchase stays together with its pantry
changes. If one such action cannot fit, sync stops before sending anything.

The optional `checkout` capability checks that the grocery still exists
in the transaction that updates the pantry. With `checkoutReview`, the
server also compares the name, quantity, unit, category, note and checkmark
with the request the phone last saw. A conflict rejects the entire batch,
including any cook. Review the purchase in **Sync and Storage**. You can
still refresh while uploads are paused. If you already used up the batch,
the app keeps the updated request without asking you to review stock.

For older servers the phone checks the shopping list before upload. An
edit after that check can still be lost. Servers without `checkout` can
also accept the same purchase twice if two devices sync together. Update
the server and the app to protect against both cases.

When two people change the same pantry or grocery amount, open **Sync and
Storage** to compare the phone and household values. Choose which number
and unit to keep together, then confirm. Other changes such as notes and
checkmarks stay in place. You can review offline. Sync again when ready,
or let automatic sync resume if enabled. Pull down during a review to
check the latest household values without sending your edits.

The optional `amountReview` capability checks each edited measurement in
the same transaction as the batch. Pantry deductions still combine with
refills in the same unit. A changed unit or a conflicting absolute amount
stops the batch, including any cook. Earlier v1 servers allow a separate
check before upload. Update the server to protect against changes between
that check and the upload.

If two cooks edit the same recipe ingredients or instructions, open
**Review recipe changes**. Compare the lists, then choose the household
version, keep yours or save both recipes. Keeping both leaves the meal
plan and cooking session on the original. A new copy holds your version.
A change to the ingredients alone can still sync alongside someone
else’s change to the steps. Refresh works while uploads are paused.

The `recipeReview` capability checks the previous lists in the same
transaction as the upload. It compares each changed list in order,
including quantities, units, notes and pantry matches. A later change
can trigger another review. Older v1 servers only allow a separate
check before upload and can miss a change made immediately afterward.

If another member deleted a row you changed, save a new copy
of any edits you want to keep and remove the obsolete row before retrying.
Use HTTPS for any public server.

### Import a local kitchen

Select **Settings → Companion server → Import local kitchen** in the
destination kitchen. This requires a server with `companion:importPreview`.
Sync any outstanding server edits first. Review the kitchen name and list of
changes, then choose **Import now** or **Confirm matches**. Cancel leaves
both kitchens unchanged. The review reads server data without uploading
local records or photos. A changed match list requires a new review.

Each server record can match one local record. Pantry matches use name,
location and unit. Shopping uses name and checked state. Recipes use title,
and meal plans use the paired recipe, date and slot. Used and wasted items
match by name, day, outcome and expiry date. Existing server records win.
A local photo can fill in a missing recipe photo. A new lot skips its
nutrition label if the kitchen already has stock with that food name.
Product facts, cooking sessions and timers stay on the phone.

Review again for the next batch when there are more than 180 records or
the changes or photos reach the size limit. Refresh after an interrupted
import to check the saved result. Each destination keeps its own record of
imported and matched items, even across restarts and server deletions.
The local originals remain separate. Subsequent edits to them do not sync
to the server. Older outcomes can be imported even though the offline
server view only downloads two months of outcomes. iCloud kitchens cannot
be used as the source of a companion import.

### Community through your server

Open **Community** in a connected kitchen. Review the server address and
guidelines. The kitchen server handles searches, recipe requests and saves.
The current server matches recipes against the selected kitchen’s stock.
It handles common plurals and treats staples like salt as available. Refresh
after a stock change syncs. Older servers use the phone’s local matches.
Public images can load from the image host. New copies are shared with the
selected kitchen.

Tap the kitchen and profile name above the feed. You can edit your public
name and bio, refresh your account or switch to direct browsing. To follow
cooks, like recipes, rate dishes or post tips, link your Community account
on the server’s website first. Guest browsing and saving work without it.
Server filters apply across that server account’s kitchens. To undo a
block or hide, open **Settings → Community → Server filters**. If the
server can’t confirm a hide, the phone keeps hiding the item locally.

**Save recipe** checks for an existing server copy before requesting a
new one. If the connection fails, try again. **Download saved copy** gets
the existing recipe without uploading other edits. Finish pending sync
or cooking first. Find downloaded recipes under **Recipes** when offline.

**Use direct Community instead** switches to this phone’s separate
Community account and filters. The web server keeps the linked account token.

#### Older Community services

On older servers, **Search and save** shows up to 50 matching recipes.
The phone checks pantry matches and keeps hides and blocks on this device.
Reporting prepares a draft you can review and send by email. Social features
and recipe updates require a newer service. These limits also apply when
browsing an older Community address directly.

When connected to an older kitchen server, Android saves a private copy
of the recipe you reviewed in the selected kitchen. This server version
can’t look up a saved Community recipe by publication. Android remembers
the server ID on this phone. If you see **Check your kitchen**, check
Recipes on the server first. **Save again** can create a second copy if
the first write succeeded. Copies saved this way have no server update
link. The server attaches photos in a second step so other kitchen
members can open them. If that step fails, tap **Save recipe** to get
the existing copy. The phone won’t upload the photo a second time.
Direct saves keep their local link and open offline.

#### Publish from a server kitchen

Choose **Recipe actions → Publish to community**. In a server kitchen Android
uses the linked Community profile by default. Confirm the server, cook
and Community address. If the copy needs syncing, **Sync kitchen** asks
before sending all pending kitchen edits. Sharing is a separate step.
Review the recipe again after syncing.

Choose **Unlisted** for link access or **Public** for discovery in the feed.
Ingredient notes are shared. Private recipe notes, nutrition and pantry
links stay in the kitchen. Photo and source link start off for each new
review. Turn on the ones to include, even on an update. Android sends a
new JPEG of the selected pixels. The server checks that the recipe,
account and publication still match the review before sharing.

Tap your name in **Community → My shared recipes** to find links and
remove a publication, even if the original kitchen recipe is gone.
**Unpublish** leaves saved copies alone. If a reply is lost, check this
list before retrying. Android never queues a public post for later.
Older servers without the reviewed publishing operations need a server
update. **Use direct Community instead** explicitly selects the phone’s
separate account. A direct publication has a separate identity.

For copies saved through the server, open **Community → Recipe updates**
or look for a notice in the saved recipe. Android checks when you open
Community or resume the app after accepting the guidelines. Checks run
at most every 15 minutes unless you choose **Check for updates**.

**Not now → Skip for kitchen** skips the offered revision for everyone.
**Update → Replace shared copy** changes the kitchen’s title, summary,
photo, tags, servings, time, ingredients and steps. Notes, nutrition,
favorites and cooking history stay. Sync pending edits to the fields being
replaced and finish cooking first. On newer servers, a change to either
the offer or the shared recipe requires a fresh review. Older servers use
the latest revision when they receive the action. If a reply is lost,
check for updates and sync the kitchen before retrying.

### Cooking in a server kitchen

The preview uses the phone’s last known stock. On the last recipe step,
tap **Update my pantry** and choose how to apply the meal.

- **Cook on server** sends the kitchen’s pending edits and uses current
  shared stock. For a large upload, the deduction runs only in the last
  batch. It can use a recipe or meal created offline. A planned
  meal uses its saved portions and is marked cooked in the same transaction.
  Check **Add missing items to shopping** to include any shortages the
  server finds, even when the phone predicts none. This requires a server
  advertising the `cooking` capability.
- **Update offline** uses the displayed amounts and sends the changes
  with the next sync. If you use up an item, the offline server copy keeps
  it at zero so syncing can preserve a refill added by another member.
  Coordinate offline cooking with other members to avoid independently
  logging the same meal.

If a reply is lost, choose **Check result**. The server returns the original
receipt or cancels the interrupted operation before you can try again.
**Refresh pantry** means cooking succeeded and only the download remains.
These recovery steps also work after reopening the app. When a session
expires, close the cooking screen and sign in to the same server kitchen
in Settings to retrieve its receipt.

### Ask Sous Chef

When Gemini Nano is ready and enabled, tap **Recipe actions → Ask Sous
Chef** on a recipe or **Ask** in cooking mode. Choose a starter question
or type up to 500 characters. Ask follow-ups in the same window. Closing chat discards
the conversation and leaves cooking and timers running.

The model uses the original title, servings, ingredient names and amounts,
steps, your question and up to four recent exchanges. Very long recipes
or conversations may be shortened. It does not receive pantry mappings,
photos, private notes or household membership. The app uses the device
model only and never sends the conversation to your companion server.

### Recipe ideas

Open **Cook → Suggest a recipe**, **Recipes → + → Recipe ideas**,
or **Kitchen assistant → Recipe ideas**. Check **Settings → Intelligence
and Lookups** for model readiness. A ready on-device model is selected
first. A companion kitchen also offers **Your server**. The two options
keep separate request text. A failed generation never forwards your
prompt to another provider.

**On device** works in local, iCloud and companion kitchens. **From my
pantry** considers up to 60 in-stock names and amounts from the selected
offline kitchen. **Use what expires soon** puts dated items first.
**Anything** works without a pantry and omits all inventory. This choice
persists. Up to eight recent titles per mode stay in memory to encourage
variety. The model receives only your request, recent titles for that mode
and any included pantry details. Device dictation may use an online speech
service. The live preview is read-only. If the answer contains an invalid
recipe, Sous Chef discards it and makes one more on-device request for a
shorter recipe. **Stop** discards the preview and keeps
your request. Check the completed recipe and make any edits before
**Save**. Normal sync settings apply to saved recipes.

**Your server** uses the companion kitchen’s synced pantry. The server needs `recipeIdeas:preview` and `recipeIdeas:generateReviewed`,
an active provider configured in Integrations and at least one in-stock item.
It supports up to 100 inventory batches and three requests per minute per
kitchen. Sync first if you want the provider to see recent offline edits.

Check the kitchen, provider, model and pantry count. Type or dictate up to
1,000 characters, tap a suggestion or leave the request blank. **Suggest
a recipe** sends your request to the server. It shares your request and
in-stock item names, amounts and units with the named AI provider. Provider
charges may apply. The key stays on the server. Opening the screen and
refreshing the preview never call the provider. If the pantry or provider
changes, refresh the details before trying again.

**Stop** cancels the phone’s request and keeps your prompt. The provider
may still finish processing it. There is no automatic retry. Review the
draft in the recipe editor, including amounts, allergens and cooking times.
**Cancel** returns to your prompt. **Save** writes the recipe to the
selected offline server kitchen, where the usual sync settings apply.
Saved recipes and Cook’s pantry matching work offline. Local and iCloud
kitchens never send stock to the server for ideas.

### Disposable HTTPS test

The separate `companionCheck` app trusts a one-day test certificate only
for `127.0.0.1`. The ordinary debug and release apps omit that certificate.
No device trust settings change. Run from `android/` with a standalone
build in `../.next/standalone`, no packaged `.env` files, OpenSSL 3,
and an unlocked test phone selected by `ANDROID_SERIAL`. Use free ports
18065 through 18067. Start in a fresh shell.

```sh
umask 077
certs=$(mktemp -d)
for name in trusted other; do
  openssl req -x509 -newkey rsa:2048 -sha256 -noenc -days 1 \
    -subj /CN=127.0.0.1 -addext subjectAltName=IP:127.0.0.1 \
    -keyout "$certs/$name.key" -out "$certs/$name.pem"
done
./gradlew -PcompanionTestCertificate="$certs/trusted.pem" \
  :app:assembleCompanionCheck :app:assembleCompanionCheckAndroidTest
adb install -t app/build/outputs/apk/companionCheck/app-companionCheck.apk
adb install -t app/build/outputs/apk/androidTest/companionCheck/app-companionCheck-androidTest.apk
node fixtures/companion-https.mjs "$certs" &
fixture=$!
```

Wait for `Disposable HTTPS fixture ready`. The background test uses the
separate test package’s actual session vault and kitchen selection. Use
a fresh installation. It waits for Android to run each job on an available
network, so battery restrictions or scheduling delays can cause a timeout.
If installation or forwarding fails, stop and clean up only the packages
and ports created by this run.

```sh
adb reverse --no-rebind tcp:18065 tcp:18065
adb reverse --no-rebind tcp:18066 tcp:18066
adb shell am instrument -w -e disposableServer true -e disposableTls true \
  -e class com.georgevina.souschef.ServerBackgroundDeviceTest,com.georgevina.souschef.CompanionServerDeviceTest \
  com.georgevina.souschef.companioncheck.test/androidx.test.runner.AndroidJUnitRunner
adb reverse --remove tcp:18065
adb reverse --remove tcp:18066
adb uninstall com.georgevina.souschef.companioncheck.test
adb uninstall com.georgevina.souschef.companioncheck
kill -TERM "$fixture"
wait "$fixture"
rm -f "$certs/trusted.key" "$certs/trusted.pem" "$certs/other.key" "$certs/other.pem"
rmdir "$certs"
```

Expect two passing tests and a successful fixture exit. The fixture reports
secure cookies, at least one failed handshake and zero requests to the
untrusted endpoint. It removes its own temporary SQLite directory on exit.
The test uses the actual sign-in, switch, photo sync, offline recovery
and sign-out flows. It does not exercise a public certificate authority,
router, split DNS or a reverse proxy outside the test machine.

### Isolated server test

Use a standalone build of this repository with a new temporary
`SOUS_CHEF_DATA_DIR`, sign-up enabled, and no production credentials.
Bind to loopback and set `APP_URL=http://127.0.0.1:18064`, `PORT=18064`
and `HOSTNAME=127.0.0.1`. With debug and instrumentation APKs
installed, forward only this port to the device. The tests create random
accounts and isolated test kitchens, use separate Android Keystore aliases
and database filenames, and verify sign-out. Keep the screen unlocked for
the Compose test. The other four test classes run without a visible
activity. They cover the foreground scheduler, shared cooking, offline
refills, interrupted uploads and imports into a populated kitchen.
One test drops the first reply for a recipe and 405 planned meals, adds
a note offline, reopens the database, checks the recipe links and removes
the test plan. Another drops a note acknowledgement, updates the expiry
on the server and reopens the kitchen under another time zone. It changes
only the test process’s time zone and restores it afterward. The paused
cook test replaces ingredients and steps on the server, changes servings,
reopens the offline copy and checks that the meal cannot deduct stock
after removal. The reconnection test removes and restores a test member’s
access after a lost reply. It checks the shared and personal kitchens before
and after manual sync. The checkout test stocks the same grocery on two
accounts, loses the second reply and checks both review choices. Another
test edits tea and oats during checkout, revises tea again after review
and drops both a rejection and a successful reply. It checks that the
owner sees the latest tea request and one pantry lot of each item.
It then checks that refresh replaces the review when the owner deletes
a revised request for rice. The amount test changes rice and tea during
an upload, loses the rejection, reopens the offline kitchen and verifies
both amount choices, notes and the grocery checkmark. A separate test
expires the session after
a lost rejection and checks that one sign-in restores the review without
publishing a note. All five classes require the opt-in argument.

```sh
adb reverse --no-rebind tcp:18064 tcp:18064
adb shell am instrument -w -e disposableServer true \
  -e class com.georgevina.souschef.CompanionServerDeviceTest,com.georgevina.souschef.ServerAutoSyncDeviceTest,com.georgevina.souschef.ServerCookDeviceTest,com.georgevina.souschef.ServerImportDeviceTest,com.georgevina.souschef.ServerCheckoutDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
adb reverse --remove tcp:18064
```

Stop the disposable server and remove only its temporary directory afterward.

For the separate recipe idea test, preload the [local provider fixture](fixtures/idea-provider.mjs)
in a fresh standalone server. It replaces outbound fetches with a single
expected response and checks the submitted pantry. Use a clean environment
and a fresh empty data directory. From the repository root, run this in
one terminal and stop it after testing.

```sh
fixture_dir=$(mktemp -d)
env -i PATH="$PATH" HOME="$fixture_dir" SOUS_CHEF_DATA_DIR="$fixture_dir/data" \
  SOUS_CHEF_ALLOW_SIGNUP=true SECRETS_ENCRYPTION_KEY="$(openssl rand -hex 32)" \
  SOUS_CHEF_TEST_IDEAS=fixture HOSTNAME=127.0.0.1 PORT=18064 \
  APP_URL=http://127.0.0.1:18064 NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 \
  node --import ./android/fixtures/idea-provider.mjs .next/standalone/server.js
```

In the other terminal, use the debug APK and test APK. Only run this
against the fixture server. It should report one local provider call.

```sh
adb reverse --no-rebind tcp:18064 tcp:18064
adb shell am instrument -w -e disposableServer true -e mockIdeas true \
  -e class com.georgevina.souschef.RecipeIdeaDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
adb reverse --remove tcp:18064
```

## Kitchen assistant

Tap the waveform beside Settings, open **Shopping → ⋮ → Kitchen assistant**,
or follow `souschef://assistant`. Choose an action first. The link only opens
the screen.

- **Add groceries** accepts up to 100 items per review. Try “milk, eggs and
  mac and cheese.” Open items and repeated names are skipped. A purchase
  already in the cart can go on the list again.
- **Check off** moves every matching open row into the cart. **Ran out**
  shows the batches that will drop to zero and adds the food to Shopping
  if needed. If several different foods match, enter a more specific name.
  Review the rows and tap **Confirm changes** to save, or **Edit** to go back.
- **On hand** filters by storage location. **Use soon** includes past dates
  and looks ahead one to 30 days. **Shopping list** shows open items.
- **What can I cook?** uses the same ranking as Cook and shows up to three
  recipes that use your stock. **Find recipe** searches titles, ingredients
  and tags. A search also shows matching pantry items and open groceries.
  Tap a recipe to cook or add its missing ingredients.

Typing works offline. **Speak** opens your device’s speech service and
requests offline recognition. The service may use a network connection.
A speech result only fills the field. **Read aloud** looks for an installed
offline English voice. The app does not request microphone permission.

## Kitchen shortcuts

Open **Settings → Shortcuts**. Tap an action to try it in the current
kitchen. To create a Home screen shortcut, tap **Pin** and approve the
request in your launcher. If your launcher doesn’t support pinning, you
can still open the actions in Settings. Pinned shortcuts contain a fixed
action name. They follow the kitchen selected when you tap them and never
store a household ID, search term or recipe name.

For a direct link, append one of these names to `souschef://assistant/`.
For example, `souschef://assistant/fridge` shows food in the fridge.

| Group | Link names |
| --- | --- |
| Groceries | `add-groceries`, `check-off`, `ran-out`, `shopping-list` |
| Food on hand | `on-hand`, `pantry`, `fridge`, `freezer`, `expiring` |
| Recipes | `suggest`, `find-recipe`, `recipe-ideas`, `import-link`, `import-text` |
| Plan and cook | `plan`, `use-it-up`, `cook-now` |

**Suggest a recipe** looks through saved recipes. **Recipe ideas** opens
a draft request for review. **Resume cooking** returns to an active session
or opens Cook. Import actions open an empty form. Grocery edits still need
review and confirmation. If an editor is open, finish it first.

The app declares [Android App Actions](https://developer.android.com/develop/devices/assistant/get-started)
for opening these features and searching your kitchen. Search terms are
matched on the device. Your voice service may process spoken requests
online. Live voice routing and placement on a physical launcher still need
verification. The installed debug build can use the Settings actions and
links independently.

## Home screen

Long press the Sous Chef icon after opening the app to find **Add groceries**,
**Use soon**, **Use it up** and **Import recipe**. Launchers decide how many
shortcuts to show. The add and import actions open editors for review.

Choose **Widgets → Sous Chef** in the home screen widget picker. Resize a
widget to see more detail. The widgets follow the kitchen open on this phone.

- **Shopping List** counts unchecked items and lists the oldest first.
  Tap to open Shopping.
- **Use Soon** follows the expiry window in Settings. Tap to open Pantry
  with that filter. A wide widget includes storage locations.
- **Tonight’s Meal** shows an uncooked meal for today, preferring dinner.
  Missing ingredients use the planned portions. Tap to open the plan.
  Make the widget taller to see more of a long title. A wide widget can
  show the planned servings and a separate link to the saved recipe.

Changes to the active kitchen refresh these views. Android may delay the
scheduled refresh at a meal boundary or midnight while the phone sleeps.
A short, wide widget can show the open count and names, the first two
expiry dates or the planned meal with its readiness label.
Opening the app refreshes the widgets again. Widgets use the saved local
data, including offline edits. They do not contact iCloud.

## Build and check

Open this directory in Android Studio or use JDK 17, Android SDK platform 35,
Build Tools 35.0.0 and platform tools. Set ANDROID_HOME to the SDK location.
Run from this directory in a full checkout. Gradle imports the shared food
data and debug web assets directly from the repository.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. It uses the
package `com.georgevina.souschef.debug`. The debug signing key is local to the
build machine. Keep it for future updates that preserve the device database.

### Barcode preview check

Install the debug app and debug test APK on an unlocked device. This
test uses generated YUV frames and needs no camera or library access.

```sh
adb shell am instrument -w -e class com.georgevina.souschef.BarcodeCameraDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

Two different products appear in the same frame. Only the one inside
the crop should be highlighted and confirmed. The test also checks that
stopping before a callback discards it and that invalid frames close.
A separate test uses a temporary kitchen to cancel a refill, rescan,
save and reopen the same item. A typed barcode check uses two out-of-stock
batches with the same name. It verifies the matching package, quantity,
location, notes and package nutrition after reopening the kitchen.

For a physical check, use a disposable kitchen, choose **Scan offline**
and aim at a real package. Check the line at different zoom levels,
verify the draft digits against the package, then cancel without saving.

### Isolated Pantry check

With both debug APKs installed, run this from an unlocked phone’s launcher.

```sh
adb shell am instrument -w -e class com.georgevina.souschef.PantryDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

The test creates a disposable six-item kitchen, swipes a **Use soon**
row, checks its storage row, follows a reminder destination, filters
search results and reopens the database to verify every item. On a
portrait phone the test changes Compose density inside the fixture to
exercise a 669 dp window, then restores the original width. A second
test opens the empty pantry editor, cancels a drag and exercises the
four swipe actions, the past-date prompt and a refill.

A third test opens the summary at 669 dp, filters the list and edits one
of two milk batches from **See all**. It checks the monthly totals,
the change from three days to one day, double text size, the phone
sheet and a simulated 820 dp layout. It reopens the disposable database
and checks every batch, recipe and outcome.

A fourth test starts from two empty batches, restores a name from
an accent-insensitive match, changes both refill switches and steps from
half to one and a half. A second SQLite connection runs the normal sync
engine against simulated owner edits. The editor merges a note, catches
a second amount change during review and saves the household amount
alongside a new brand. Only the quantity, note and brand should upload,
each in a separate update. Pass `-e captureEditor true` to keep
`editor-refill.png` and `editor-review.png` in the debug app’s cache.

Pass `-e capturePantry true` before the runner to keep synthetic screenshots
in the debug app’s cache as `pantry-fixture-*.png`. The new captures are
`strip`, `location`, `dashboard`, `outcomes`, `strip-large`, `expiry-large`,
`phone-panel` and `dashboard-wide`. The other tests capture `home`,
`storage`, `filtered`, `paired`, `swipe-list` and `swipe-stock`.

### Isolated reminder check

With both debug APKs installed, run this from an unlocked phone’s launcher.

```sh
adb shell am instrument -w -e class com.georgevina.souschef.ExpiryDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

The test sends both reminder actions to a foreground test activity using a
disposable kitchen. It does not request permission or post a notification.
The second check tops up one grocery using the revealed **Add to list**
button, repeats the full swipe, cancels a replacement cook and resumes
a paused recipe with a timer. Pass `-e captureCookList true` before the
runner to save the synthetic list and revealed action in
`cache/cook-list-fixture*.png` in the debug app.

For real delivery on an unlocked test phone, set `serial` to its USB serial.
Use a fresh, separate package. The opt-in build has no Internet permission,
launcher icon, incoming shares or app links. Only this installation needs
notification access. The activity requires the system dump permission.

```sh
./gradlew -PreminderCheck=true :app:assembleReminderCheck
pixel() { adb -s "${serial:?Set the USB serial first}" "$@"; }
pkg=com.georgevina.souschef.remindercheck
if pixel shell pm path "$pkg" | grep -q '^package:'; then
  echo "Stop. The test package is already installed."
  exit 1
fi
pixel install app/build/outputs/apk/reminderCheck/app-reminderCheck.apk || exit 1
pixel shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS
checkReminder() {
  pixel shell am start -W -f 0x18000000 -n "$pkg/com.georgevina.souschef.ReminderCheck" --es step "$1"
  sleep 2
  pixel shell run-as "$pkg" cat files/reminder-result
  echo
}
checkReminder arm
```

Expect `armed` and a Unix timestamp. The fixture schedules a reminder on
a silent channel and changes the milk to yogurt. Once back at the launcher,
run `pixel shell am kill "$pkg"` and confirm `pixel shell pidof "$pkg"`
is empty. Force stop cancels alarms. Wait for the alarm, allowing for
[Android delivery delays](https://developer.android.com/develop/background-work/services/alarms).
Look for ID 301 with `pixel shell dumpsys notification | grep -F "$pkg" | grep NotificationRecord`.
Leave the notification in place.

1. Run `checkReminder cook`. Expect `opened cook` and only Vanilla yogurt
   in **Use it up**. The check reads the posted notification, verifies the
   updated name and next reminder, then invokes its content intent.
2. Run `checkReminder pantry`. Expect `opened pantry` with only yogurt in
   **Use soon**. This uses the notification’s **Show in Pantry** action.
3. Run `checkReminder switch`. Expect `cleared` and verify that no alarm or
   notification remains. This checks that the original kitchen is intact.
4. Remove only the package freshly installed above with `pixel uninstall "$pkg"`,
   including after a failed check.

For cooking timers, repeat the installation above with a fresh package.
Use `checkReminder timers` in place of `checkReminder arm`. Expect `timers`
and a Unix timestamp about 25 seconds ahead. Verify one countdown (ID 201)
and stop the background process at the launcher as above. Wait for two
finished notifications (ID 202) and the countdown to disappear. Android
may also post a group summary.

1. Run `checkReminder stopTimer`. Expect `sent stopTimer`. Only the Rice
   alert should go away.
2. Run `checkReminder openTimer`. Expect `sent openTimer`. This checks
   that Beans remains and both deadlines are still saved. It then invokes
   **Open**. Confirm Cook resumes Lemon rice with both timers done.
3. Remove the fresh package with `pixel uninstall "$pkg"`.

To check the optional lock screen countdown, use a separate fresh
installation with notifications allowed and the same silent channels.
Run these four steps before the two 25-second timers finish.

```sh
checkReminder clockStart
checkReminder clockHide
checkReminder clockShow
checkReminder clockCheck
```

Expect `timers` with a timestamp, `clockHide requested`, `clockShow
requested` and `clockCheck verified` with the exact alarm access state.
Each launch reads the previous notification from Android before changing
it. The private countdown keeps the same deadline when the preview is
removed and restored. At the launcher, stop the package process as above
and wait for both alerts. `checkReminder timerTiming` compares their
posting times against the saved deadlines. Repeat **Stop** and **Open**
and remove the temporary package. This checks the data Android received.
It does not change the lock or verify what a locked phone displays.

To compare foreground and background delivery, start with a fresh offline
installation and grant notifications as above.

1. Run `checkReminder timersAcrossScreens`. Expect `timers`, two Unix
   timestamps and the exact alarm access state. Open Settings in the app
   before Rice ends at 25 seconds. Check for a finished notification (202),
   a continuing countdown (201) and no duplicate in-app banner.
2. Return to the launcher. Run `pixel shell am kill "$pkg"` and confirm
   `pixel shell pidof "$pkg"` is empty before Beans ends at 85 seconds.
   Allow for inexact delivery. Wait for two finished alerts and no countdown.
3. Run `checkReminder timerTiming`. This matches the posted alerts to the
   saved deadlines and reports each delay in milliseconds. Repeat the
   **Stop** and **Open** checks above and uninstall the fresh package.

To check timers across a notification grant on Android 13 or later,
install the fresh offline package as above and **skip the initial
notification grant**. Use a test phone where the package starts with
notifications off. Use a new installation for each pass.

1. Run `checkReminder timersMuted`. Expect `muted` and two Unix timestamps.
   Rice ends in 12 seconds and Beans in 70. From the launcher run
   `pixel shell am kill "$pkg"` and confirm the process has exited.
2. After Rice ends and before Beans ends, grant notification access to
   this package with `pixel shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS`.
   Run `checkReminder timersAllowed`. Expect a Beans countdown alone.
3. Run `checkReminder timersAway`. The countdown should clear at the
   kitchen switch. Run `checkReminder timersBack`. The test verifies
   removal before returning to the original kitchen. Expect the same
   Beans deadline and the reported exact alarm access state.
4. Kill the background process again. Wait for one finished notification
   (ID 202) and no countdown. Android may delay delivery. Run
   `checkReminder openTimer`. Confirm the recipe shows both timers done.
5. On a second pass use `checkReminder finishedAway` in place of
   `checkReminder openTimer`. It confirms only Beans alerted and switches
   kitchens while the alert is still posted. Run `checkReminder finishedBack`
   to verify both timers survived and neither alert was replayed.
6. Remove the temporary package after each pass with `pixel uninstall "$pkg"`.

For reboot and exact alarm permission changes use a fresh disposable emulator only.
The check package declares the same optional **Alarms & reminders** access
as the app. The ordinary checks above need only notifications. Use the
same installation and shell function with the emulator serial, replacing
`checkReminder arm` with `checkReminder restart`. Expect `armed` and the
reminder timestamp, then `timers` with the Rice and Beans timestamps
(120 and 165 seconds ahead) and the initial exact alarm access state.
If the result still says `starting`, read the result file again. Open
the package’s system settings with the command below.

```sh
pixel shell am start -a android.settings.REQUEST_SCHEDULE_EXACT_ALARM -d "package:$pkg"
```

1. Enable access, then reboot the disposable emulator. Unlock if required.
   Verify the yogurt reminder and tomorrow’s scheduled reminder. In the
   shade tap **Stop** on Rice and **Open** on Beans. Both should be done
   in Lemon rice. Tap **Show in Pantry** on the reminder. Close the cooking
   screen and check that **Use soon** shows only yogurt.
2. Repeat with a fresh installation. Enable access. After the Rice alert,
   disable access before Beans finishes. Leave the app closed. Check
   `pixel shell dumpsys alarm` for one pending inexact `COOK_TIMER_DUE`
   alarm. Allow for delayed delivery. Expect one alert per timer, then
   no pending timer alarm. All fixture channels are silent.
3. Remove only the new test package after each run. Test sound separately.

### Isolated launcher check

Use a fresh disposable emulator with a launcher that supports pinning.
This check adds real widgets to its home screen. Build and install the
offline package from the [reminder check](#isolated-reminder-check) above
and define `pixel` and `checkReminder` with the **emulator** serial.
Use `-f 0x10008000` in that function for the widget check so the disposable
app’s previous task closes before the fixture switches its selected database.
Skip the notification grant and the `arm` step. Wait for each activity
to finish. If the result is still `starting`, read it again with
`pixel shell run-as "$pkg" cat files/reminder-result`.

1. Run `checkReminder widgetSeed` once. Run `checkReminder pinShopping`,
   `checkReminder pinExpiry` and `checkReminder pinTonight`, confirming
   each placement in the system launcher before the next command.
2. The shopping list starts with four items. Tap it, check off Milk and
   return home. Expect three remaining items. Tap **Use Soon** and expect
   the filtered pantry. Widen **Tonight’s Meal** to four columns. Tapping
   **Recipe** opens Lemon chicken. Tapping the body opens the meal plan
   with four servings and one missing ingredient.
3. Run `checkReminder widgetLocal`. Expect only Pears on the shopping list,
   no expiring food, no planned meal and no recipe link. Run
   `checkReminder widgetBack` and verify that the offline edit survived.
4. For a date change, start before local midnight. On the launcher run
   `pixel shell am kill "$pkg"` and check that `pixel shell pidof "$pkg"`
   returns no process. Leave the app closed. Allow for inexact scheduling.
   Look for Greek yogurt due today and Spinach omelet for breakfast. Check
   `pixel shell dumpsys alarm` for a new `WIDGET_TICK` at 11 AM.
5. On the emulator, confirm the labels stay readable when changing
   themes with the process stopped. Try a one-row, four-column widget
   and verify that widening or shortening it keeps the correct action.
6. Remove all three widgets. Once the launcher’s undo period ends,
   confirm that no pending `WIDGET_TICK` remains in `dumpsys alarm`.
   An entry in the cancellation history is expected.
7. Remove the test package with `pixel uninstall "$pkg"` and discard the
   emulator. The check uses only generated data and needs no account.

### Isolated rating check

Install the debug app and test APK on an unlocked test phone and start
on the launcher. Select the phone using its Android serial number.

```sh
adb -s "${ANDROID_SERIAL:?select a test device}" shell am instrument -w \
  -e class com.georgevina.souschef.CommunityRatingDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

This test uses a sample recipe and in-memory Community responses.
It checks the rating summary at 1.5× text size, adjusts the rating
through Android’s accessibility actions, posts a tip, edits by touch
and checks both choices in the removal dialog. It also displays two
tips, one with a date and one without. No account or network connection
is required. To save screenshots in the debug app, add
`-e captureRatings true` before `-e class`. The images are
`cache/ratings-fixture-average.png`, `cache/ratings-fixture-picker.png`
and `cache/ratings-fixture-tips.png`.

### Isolated Settings check

With the debug app and test APK installed, start on the launcher of an
unlocked test phone. Select the phone using its Android serial number.

```sh
adb -s "${ANDROID_SERIAL:?select a test device}" shell am instrument -w \
  -e class com.georgevina.souschef.SettingsDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

The check uses a disposable kitchen with one pending pantry item and a
synthetic member list. It opens Settings at normal size, doubles text
inside the test window, checks Back through nested pages, and selects
seven days without turning on notifications. It verifies the selection
after reopening and checks the kitchen and item again. It does not pin
shortcuts or change the phone’s text size.

For a visual check add `-e captureSettings true` before `-e class`.
The debug app writes PNGs under `cache/settings-fixture-<name>.png`
for `home`, `storage`, `people`, `days`, `intelligence` and `shortcuts`.

### Isolated recipe library checks

With both debug APKs installed, start on the unlocked launcher and run

```sh
adb shell am instrument -w -e captureLibrary true \
  -e class com.georgevina.souschef.RecipeLibraryDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

The tests use disposable offline kitchens. One compares weekly and monthly
rankings, opens a recipe beside the panel at a simulated 820 dp width,
returns to the phone layout at double text size and weighs pears twice
through Pantry. It verifies the final inventory, recipes and meals on disk.
The other checks search, favorites and returning to the same grid position.
The optional capture flag writes synthetic screens under
`cache/library-fixture-*.png`. The panel captures include `insights`,
`coverage`, `popular`, `beside`, `ranking-large`, `tags-large` and `weighed`.

### Isolated recipe detail checks

Install both debug APKs and run on an unlocked test device.

```sh
adb shell am instrument -w -e captureReading true \
  -e class com.georgevina.souschef.RecipeReadingDeviceTest,com.georgevina.souschef.RecipeEditorDeviceTest,com.georgevina.souschef.RecipeShareDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

These tests use disposable kitchens. They cover cancelling a household
recipe deletion, scaling at double text size, reopening a paused cook,
editing after a concurrent change and handling shared links during meal
planning. The optional capture flag saves `reading-detail.png`,
`reading-confirm.png` and `reading-fixture.png` in the debug app’s cache.
On Android 10 or later, `reading-actions.png` shows the menu. The captures
contain only test data.

### Isolated cooking checks

On an unlocked test phone with both debug APKs installed, run the cooking
checks from the launcher. Five use disposable kitchens. Two exercise
scaled portions, timer resumption and pantry updates. One syncs a moved
step with a different cooking time through the household button using
simulated CloudKit replies. It starts both timers, cancels the earlier one
and checks the saved session. Another changes the planned meal time and
serving count during a switch and checks the unchanged pantry. The fifth
checks a timer finishing over an unsaved pantry draft with alerts blocked,
reopens the saved step and returns to the draft. The last test opens
the timer at double text size, adjusts the duration and verifies a
saved name containing an emoji. The device clock, font settings, alerts,
shortcuts, widgets and active kitchen stay separate.

```sh
adb shell am instrument -w -e class com.georgevina.souschef.CookDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

Add `-e captureTimerBanner true` to save `cache/timer-banner-fixture.png`.
Add `-e captureCook true` before the runner to save the timer, paused
session, edited step, review, confirmation and enlarged dial screens as `cache/cook-fixture-*.png` in
the debug app. These captures contain only fixture data and use the
device’s theme.

### Isolated shopping trip check

With both debug APKs installed, start on the unlocked launcher. Run

```sh
adb shell am instrument -w -e class com.georgevina.souschef.ShoppingTripDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

All three tests use disposable offline kitchens. The quick entry test
leaves Shopping during a save, syncs with a simulated older request and
checks that the submitted text stays cleared. It forces a storage error,
retries and types the same text again before the save finishes. Add
`-e captureQuick true` to save `cache/quick-fixture.png`.

The planning test filters by aisle,
switches to a simulated 820 dp layout and back, adds missing groceries
for a planned meal and checks the trip and recipe totals. It measures
the layout at double text size and reopens SQLite to verify the grocery
edits and pending changes. Its capture names are `trip`, `aisle`,
`unlocked`, `trip-large` and `week-large`.

The removal test uses seven sample groceries.
It cancels a drag, dismisses **Delete** with Back, deletes and restores
one row and checks that a swipe during selection leaves the row alone.
It simulates a second shopper adding an item and editing a checked item
during removal confirmation. It then puts away the checked item at
double text size, reopens SQLite and verifies the list and pantry.
Add `-e captureShopping true` before the runner to save the synthetic
screens in `cache/shopping-fixture-*.png` in the debug app.

### Isolated meal planner checks

With both debug APKs installed, start on the unlocked launcher. The tests
use disposable databases and preferences. No Apple or server account is
required. To run the agenda and Shopping workflows, use

```sh
adb shell am instrument -w -e class com.georgevina.souschef.WeekPlannerDeviceTest,com.georgevina.souschef.MealEditDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

The agenda test reveals **Cook**, removes and restores a lunch with
its serving count and note, then checks the totals before and after
reopening. Pass `-e captureWeek true` before the runner to capture the
planner screens with synthetic ingredients in `cache/week-fixture-*.png`.
The Shopping test
simulates an owner’s independent grocery note and an interrupted CloudKit
write, reopens SQLite and checks that recovery sends no duplicate changes.
The meal editor test simulates an owner changing the time and servings
while you edit a note, checks the linked paused cook and recovers a lost
reply after reopening. Add `-e captureMeal true` to capture the synthetic
editor in `cache/meal-fixture.png`.

### Isolated invitation check

With both debug APKs installed on an unlocked phone, run the following.

```sh
adb shell am instrument -w -e class com.georgevina.souschef.InvitationDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

A synthetic invitation waits for the recipe editor to close. The first
connection simulates a site verification failure. Tapping **Try again**
opens a simulated shared kitchen and leaves the local food separate.
Add `-e captureInvite true` before the runner to save the dialog in
`cache/invite-retry-fixture.png`. A second test drops the simulated
connection just after sending the code. It checks for a single send,
instructions for checking existing membership, and the original food in
the local database. Both checks run offline by default.

Only while the development host has no DNS record, add
`-e verifyMissingInviteSite true` to test the first connection with
Chrome’s real site verification service. The expected result is
**Try again** without opening a tab. The second connection still
uses the simulated shared kitchen.

### Isolated household sync check

With both debug APKs installed on an unlocked phone, run the following.

```sh
adb shell am instrument -w -e class com.georgevina.souschef.HouseholdRefreshDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

The tests use a disposable kitchen and simulated CloudKit gateway. They
check tab closure, manual retry, cancelling from the phone and reopening
SQLite with the original pending edit. They also check explicit sync,
interrupted uploads and an offline stock adjustment
while the household changes units. They also cover a lost reply followed
by new deductions on both devices. A planned meal spends one liter
of milk before losing its upload reply. The phone keeps the completed
meal while reviewing the milk. Add `-e captureAmount true` before the
runner to save these synthetic reviews in `cache/amount-fixture.png`,
`cache/lost-amount-fixture.png` and `cache/lost-cook-fixture.png`.
The recipe tests edit one instruction,
reopen the kitchen after a conflict, cancel a decision and save both
versions. One test loses an upload reply before both cooks edit again.
A combined test interrupts a milk adjustment and a pita recipe edit in
one upload. It keeps the household’s milk amount and both versions of
the recipe. Sync stays disabled until both decisions are saved.
Add `-e captureRecipeReview true` to save the comparisons in
`cache/recipe-review-fixture.png` and `cache/lost-recipe-review-fixture.png`.

### Isolated checkout check

Run this with both debug APKs installed on an unlocked test device.

```sh
adb shell am instrument -w -e class com.georgevina.souschef.GroceryEditDeviceTest,com.georgevina.souschef.PurchaseDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

These tests use disposable SQLite kitchens and an in-memory CloudKit
gateway. One test merges a quick request into the older household
request, checks it off and puts it away. After a simulated lost reply,
the next sync recovers one batch with the owner's note. The other
tests cover both choices for conflicting grocery notes,
keeping independent edits, changing a checked quantity through a second connection,
stocking two items offline, a lost upload response and reopening a competing
checkout. A second review reopens two edited household requests,
cancels a removal, then removes one request and keeps the other. Both
pantry items survive. Add `-e captureCart true` before the runner to save
the synthetic reviews to `cache/purchase-fixture.png`,
`cache/conflict-fixture.png` and `cache/updated-request-fixture.png` in
the debug app. Add `-e captureGrocery true` to save the item review at
normal and double text sizes to `cache/grocery-fixture.png` and
`cache/grocery-large-fixture.png`. These checks change the test screen’s
text size only.

### On-device model checks

With the debug app and its test APK installed, check model availability
and the local aisle write using disposable records. This command never
requests a model download.

```sh
adb shell am instrument -w -e class com.georgevina.souschef.DeviceModelTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

To test the review dialog with offline rules, unlock the phone and use
`com.georgevina.souschef.AisleReviewDeviceTest` as the class instead.
It cancels, reopens the review and applies one change in a disposable
database.

With the phone unlocked, use `com.georgevina.souschef.DeviceIdeaUiTest`
to exercise the live preview, both pantry modes, cancellation, edits and
offline save with a controlled response. It uses isolated preferences and
a disposable household database for generation. It also checks actual
availability and verifies that a manual import survives a visit to Ideas.

Run `com.georgevina.souschef.RecipeChatDeviceTest` for streaming, follow-up,
retry and cancellation with controlled responses. For a two-turn live
scaling check, use `DeviceModelTest` with `-e liveChat true`. Look for
“Live recipe chat completed both turns” to distinguish success from a skip.

Run `com.georgevina.souschef.ReadingDeviceTest` with the screen unlocked
for a two-page recipe and a food package. The test uses debug images, real
offline text recognition, controlled model responses and disposable local
files. To check real on-device extraction, use `DeviceModelTest` with
`-e liveReading true`. Look for “Live recipe and label extraction validated”
in the output. The runner skips that check when the model is unavailable.

For an explicit preparation test, pass `-e prepareModel true` before
`-e class`. It requires unmetered Wi-Fi and 8 GiB of free storage.
Run again with `-e liveModel true` to check real aisle and storage
answers for fixed grocery examples on a ready device. Check the printed
status and both answers. The live test is skipped when the model is
unavailable. Pass `-e liveRecipe true` with `DeviceModelTest` to request
a real recipe from a ready model using only fixed example foods. Look
for “Live recipe validated” in the output. A passing runner summary alone
can include skipped checks. No kitchen data goes to an external provider.

Live preparation and inference use a visible test activity. Leave the phone
unlocked with the test in front. Once the model is ready, run the combined
check below. It includes a real pantry-based recipe draft, review, title
edit, save and offline reopen. The scanner tests switch from controlled
answers to Gemini Nano for the generated package and cookbook images.
The opt-out case still runs without the model.

```sh
adb shell am instrument -w -e liveModel true -e liveRecipe true \
  -e liveReading true -e liveChat true \
  -e class com.georgevina.souschef.DeviceModelTest,com.georgevina.souschef.LiveIdeaDeviceTest,com.georgevina.souschef.ReadingDeviceTest \
  com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
```

## Isolated server Community test

Install both debug APKs as described below. Start the loopback fixture
from the repository root with
`corepack pnpm exec vitest run --config scripts/android-server-community/vitest.config.mts`.
Use an unused port 18064 on both the test host and the phone. When ready,
run on the same host with one authorized USB test device.

```sh
(
  set -e
  adb reverse --no-rebind tcp:18064 tcp:18064
  trap 'adb reverse --remove tcp:18064' EXIT
  adb shell am instrument -w -e communityFixture true \
    -e class com.georgevina.souschef.ServerCommunityDeviceTest \
    com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
)
```

Check both the instrumented test and Vitest. The fixture runs the real
SQLite kitchen operations in memory with synthetic public responses.
It checks for pear pie ahead of a tart missing cream and validates the
public query parameters. It returns HTTP 503 after both the initial save
and a later replacement commit. The device retries the save, skips version 2, applies version 3
and reopens the recipe offline. Expect one server copy, one counted save
and one replacement. Only the phone’s deliberate notes, favorite and
nutrition edits should still be pending. The test also creates a separate
recipe, loses an unlisted publication receipt, finds the post in the linked
cook’s list and updates it to public with a JPEG and source URL. It removes
the post by ID and checks the original offline recipe. The mock checks for
private fields and duplicate requests. No live accounts or deployments
are needed.

### Pre-v2 server test

Use a checkout with commit `157f3c0` in its history. From the repository
root, run `bash scripts/android-server-community/legacy.sh`. It extracts the historical
server to a temporary directory and starts the fixture on the same
loopback port. Run the USB command above with `-e legacyFixture true`
and `-e class com.georgevina.souschef.LegacyCommunityDeviceTest`. Check for two passing
device tests and one passing Vitest test. The server checks that both
private copies landed in the second kitchen and that the interrupted
save ran only once. A second test member can read the saved photo.
The direct test uses synthetic responses and a
disposable local cache. Run the two server fixtures separately.

## Isolated Community device test

Use a test phone with an unlocked screen and authorized USB debugging.
In the Android directory, run `./gradlew :app:installDebug :app:installDebugAndroidTest`.
From the repository root start the in-memory service with
`corepack pnpm exec vitest run --config scripts/android-account/vitest.config.mts`.
It creates temporary signing keys and fictional cooks, listens only on
loopback and times out after two minutes. No deployment or account is
needed. In another terminal on the same host, run the following once
the fixture is ready. Use a single connected test device.

```sh
(
  set -e
  adb reverse --no-rebind tcp:23594 tcp:23594
  trap 'adb reverse --remove tcp:23594' EXIT
  adb shell am instrument -w -e accountFixture 23594 \
    -e class com.georgevina.souschef.CommunityDeviceTest \
    com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
)
```

Check all four device tests and the fixture result. The test APK
routes requests to the isolated service and uses a unique Android
Keystore alias and preferences file. The test checks sign-in, cook profile
counts before and after following and unfollowing, author-scoped browsing,
duplicate taps, publishing an unlisted recipe with a photo, updating the same
publication to public, taking it down, reopening and account deletion.
The service checks the posted fields and photo cleanup. A disposable
kitchen also saves a second cook’s recipe, skips one revision, applies
the next and reopens the updated copy with private fields intact. The
service checks that two save requests count once. A guest reports a
tip twice and the test checks for one open report. A signed-in cook
reports a recipe. A device test checks that the feed advances past a hidden page.
A separate test reads two synthetic pages, reopens an isolated pantry,
adds missing cream and checks the new order without another request.
The fixture disables moderator emails. The account test skips the
remote exchange when `accountFixture` is absent. It does not test public HTTPS or email delivery.

### Isolated Apple account test

Start a fresh fixture from the repository root with
`ANDROID_APPLE_FIXTURE=1 corepack pnpm exec vitest run --config scripts/android-account/vitest.config.mts`.
Use the same loopback port with one connected test phone. Run the
following once the service is ready.

```sh
(
  set -e
  adb reverse --no-rebind tcp:23594 tcp:23594
  trap 'adb reverse --remove tcp:23594' EXIT
  adb shell am instrument -w -e appleFixture 23594 \
    -e class 'com.georgevina.souschef.CommunityDeviceTest#isolatedAppleSessionReopensIosPublicationsAndRevokesBothClients' \
    com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
)
```

The fixture creates a fictional cook through the iOS endpoint, publishes
an unlisted recipe and signs synthetic Apple responses with temporary
keys. The test checks the installed return handler, repeated delivery,
the reopened Android Keystore session, the cook’s unlisted publication
and both revocations. The browser and Apple are simulated. Run the
password test separately with the default fixture.

For the on-screen test, restart the Apple fixture and replace the test
class and method above with `com.georgevina.souschef.CommunityAppleUiTest`.
It taps **Sign in with Apple** in the production dialog, substitutes the
fixture at the browser launch, opens **My shared recipes**, checks the
unlisted recipe and signs out. It uses a disposable Keystore alias.

## CloudKit on a test phone

**Connect with iCloud** uses the [direct Chrome connection](../docs/ANDROID_CLOUDKIT_PROBE.md#direct-chrome-connection).
It requires a dedicated verified site and a matching app signing certificate.
The site is unprovisioned. An unsuccessful verification keeps the current
kitchen open. Production sync is disabled by default. Use the USB option
below for the separate development test.

After a paired session ends, tap **Return to Sous Chef** or close the
Chrome tab. Switching apps during sign-in keeps the session open. Closing
Chrome mid-transfer can interrupt it. If the phone still says **Syncing…**,
tap it and choose **Cancel sync**. For **Verify sync**, choose **Sync with
iCloud** again. Sous Chef checks what arrived before sending pending edits.
You don't need to enter the same grocery or purchase again.

If sync pauses for a purchase, an amount or recipe changes,
choose **Review now** to open **Sync and Storage**. **Later** keeps your
edits on this phone. Tap the review button at the top of the kitchen
to return to that decision. Resolve the differences, then sync again.

For a [household invitation](../docs/ANDROID_CLOUDKIT_PROBE.md#opening-an-invitation),
share the branded invitation or Apple share link to **Sous Chef**. If
Android has verified the branded site, tapping the Sous Chef link can
open the same review. The invitation waits until you finish an open
editor. Switch to the local kitchen if prompted. Your saved household
and its offline edits stay on this phone. The companion server must be
disconnected before joining.

Choose **Review in Chrome** and sign in with the invited Apple Account.
If Chrome can’t connect before the first reply, check your connection
and tap **Try again**. The invitation stays in memory through rotation.
Cancelling or closing the app process clears it.

If Apple doesn’t confirm whether you joined, tap **Check access and sync**
in Chrome. The check won’t accept the invitation a second time. It keeps
your choice about reviewing local items and syncs only after verifying
access. If you lose the tab, reopen the original link with the same
Apple Account and choose **I already joined**. If access still can’t
be verified, ask the owner to check your membership.

Check the kitchen name if available. **Start fresh with theirs** keeps
your local items separate. **Bring my kitchen along** offers a review
in Sous Chef after connecting. Only confirming that review queues copies.
Choose **Accept and sync** or **I already joined**. Sync includes offline
changes you previously made to that household. If you close the review,
open the original link again. Invitations never go to the recipe inbox.

The verified site also supports [owner setup](../docs/ANDROID_CLOUDKIT_PROBE.md#creating-a-personal-kitchen).
Start from the local kitchen and choose **Create test kitchen**. Confirm
in Chrome. If the connection drops, try **Connect with iCloud** first.
Only a newly created, empty development zone can receive a test marker.

Owners can choose **Keep separate** or **Copy to iCloud** after connecting.
**Settings → Household → Review local kitchen** opens the review again.
The original stays on the phone. The next manual sync sends confirmed
copies to iCloud where other members of that kitchen can see them.

If the Apple Account changes during a transfer, reconnect with the
original account. Android keeps its offline edits. If the switch happened
during a save, sync again to verify that save before repeating an edit.
A mixed response from iCloud also pauses the transfer for verification.

Android sends independent edits in batches of up to 200 records. A failed
connection leaves confirmed batches in place. Sync again to check the
last request and send the remaining changes. A long meal plan can span
batches. A single cook, purchase or reviewed import must fit in one batch.
If it does not fit, Android keeps the edits on the phone and stops before
uploading. Reviewed imports need a separate confirmation for each group
of copies.

If someone else changes the same item during upload, Android can refresh
the household and try once more during that sync. It does this only when
the browser confirms that iCloud rejected the batch because of conflicting
versions. If the kitchen changes again, sync again when ready. A lost
reply is different. Android checks the next full download before sending
more changes and pauses if it can’t confirm the result.

If you edit a recipe offline, Android can combine changes to different
ingredients and steps, even if the other cook moved them. If the same
line changed in two ways, or the order is unclear, sync pauses. Tap
**Review recipe changes** or open **Settings → Sync and Storage**.
Compare the complete lists shown for your device and household.

If iCloud didn’t confirm a recipe upload, you may also see **Last upload**.
It shows the ingredients or steps your phone tried to send before you
lost the connection. The choices apply to the two current versions.

- **Use my changes** keeps your lists for the next sync.
- **Use household changes** replaces those lists on this phone.
- **Keep both recipes** uses the household lists on the original and saves
  your version as a new recipe. The meal plan, timers and cooking history
  stay on the original. The next sync shares the copy with the household.

Other sections keep their merged changes. Cancel leaves the decision open.
After confirming, sync again. A new edit may need another review.

If two cooks change the same amount and the unit changes, Android can
pause iCloud sync. Tap **Review amount** at the top of the screen or go
to **Settings → Sync and Storage**. Compare the two quantities and units,
choose **Use household amount** or **Use my amount**, then confirm.
Cancel leaves the choice open. Review any other items, then sync again.
Choosing an amount keeps independent edits such as a new note. It does
not convert units or send anything on its own.

If the connection dropped while sending amounts, another cook may
have changed the same items since then. **Last upload** shows
what this phone tried to send. Check the actual quantity and choose the
current device or household amount. If the household changes it again
before your choice uploads, you may need to review it again.

If you finished cooking before the connection dropped, sync again
before making another deduction. When iCloud already shows the completed
meal but the remaining stock has changed, you can review the amount
without repeating the meal or adding its missing groceries again.

When an interrupted upload includes amounts and recipe ingredients or
steps, review the amounts first. Recipe changes appear next. You can
close the app between decisions. Once you’ve saved both, tap **Sync
with iCloud**. If the upload included other changes that Android can’t
verify, it keeps the entire request on the phone and pauses sync.

For iCloud pantry items Android remembers the expiry day it first read
and keeps it while the Apple timestamp is unchanged. On a first download
or a new timestamp, the phone uses its local date. Two devices far apart
in time zones can see different days on first download.

**Settings → Household → People** shows the owner, members and pending
invitations that iCloud returns during sync. Tap **Show all** on larger
households. You may see a role label when a name is unavailable. Only the
owner can see the contact address for a pending invitation. The list stays
in memory while you work offline. Sync again after restarting the app to
refresh it.

**Manage household** is an experimental owner action for the verified
Chrome connection. Sign in with the same owner account, choose a single
email or phone number and review it before inviting anyone. Where available,
**Choose from contacts** lets you select an address. Sharing or copying the
private link takes a separate tap. You can also resend an invitation, cancel
it, remove a member or stop sharing. Removing the last person ends sharing.
These actions leave your pantry, recipes, shopping list and plan intact.
[Owner verification](../docs/ANDROID_CLOUDKIT_PROBE.md#managing-a-household)
uses intercepted responses so far. Use the Apple app for live changes
until the development site and real CloudKit behavior are verified.

**Remove test kitchen from iCloud** is a separate experimental owner
action. Confirming in Chrome would remove the development kitchen for
everyone. Sync pending work first. An [offline copy](../docs/ANDROID_CLOUDKIT_PROBE.md#removing-a-personal-kitchen)
stays editable on this phone even if the reply is lost. After switching
to the local kitchen, find saved copies under **Household → Offline kitchens**.
A new kitchen on the same account starts separately. Tests use simulated
Apple responses. Do not use a real household for this test.

To [restore a saved kitchen](../docs/ANDROID_CLOUDKIT_PROBE.md#restoring-a-saved-kitchen),
open the copy and choose **Open existing kitchen** or **Create test kitchen**.
Sign in as its original owner. Check **Review items**, then choose
**Restore items** to queue the missing rows or **Keep separate** to
decline. The next manual sync shares approved changes with everyone
in the kitchen. Original records stay in the offline copy. Reopen
**Review copy** in the owner’s Household settings to continue a large
restore after syncing each batch.

After a member first opens a shared kitchen, **Start fresh with theirs**
keeps both kitchens separate. To share a copy instead, review the list and
choose **Copy to household**. This includes notes, labels, photos, favorites
and pantry history. The next sync sends these changes to everyone in the
household. The original local kitchen stays on this phone. Use fictional
items for the development test.

You can also open **Settings → Household → Bring my kitchen along**
as a member. Sync outstanding changes first. Large kitchens may take several
rounds of review, copy and sync. A second copy skips previously copied items
in the current household cache, even if you edited them locally or another
member deleted them. [Copy details](../docs/ANDROID_CLOUDKIT_PROBE.md#bringing-a-local-kitchen-along)

For the verified Chrome connection, members also have **Preview my iCloud
kitchen** under **Household**. Sign in as the member, then open the preview
in Chrome. Back in Sous Chef, **Review items** shows the current batch.
**Cancel** discards the preview. **Copy to household** saves the batch
offline for the next shared sync. This uses your personal kitchen as it
was saved in iCloud when you opened the preview. Edits waiting on a phone
or another device are excluded. The personal kitchen stays intact. If
you also copied the phone’s local kitchen, check for duplicates before
confirming. The two sources have separate copy histories.
[Preview verification](../docs/ANDROID_CLOUDKIT_PROBE.md#previewing-a-personal-icloud-kitchen)
uses simulated Apple responses. The hosted connection still needs live testing.

**Switch to local kitchen** keeps household membership and offline edits.
For a connected member, **Leave household** requires the verified site.
Sync pending changes first, then confirm in the app and in Chrome. This
ends membership across devices and removes the shared copy from this
phone after confirmation. If the result is unclear, sync again to check
access before retrying.

If a sync can’t verify membership, pending edits stay on the phone.
A different Apple Account opens the local kitchen and hides the old
copy. Once Sous Chef confirms that your access ended, it removes the
shared copy, including unsent edits. Your local and personal kitchens
stay separate.

In Chrome, **Reopen my personal iCloud kitchen** is checked by default
when leaving or syncing an existing membership. After a confirmed exit
or loss of access, keep the tab open while Sous Chef verifies your Apple
Account again. This step never uploads anything. If your personal kitchen
has offline edits or an upload waiting for confirmation, it opens with
those changes intact. Tap **Sync** to reconcile them. Uncheck the option
to return to your local kitchen instead. The local kitchen also opens if
the account changes or the personal kitchen is unavailable.

For native test records, follow [Native debug sync over USB](../docs/ANDROID_CLOUDKIT_PROBE.md#native-debug-sync-over-usb)
and use **Settings → Household → Connect test household**. The one-use listener on
the phone exchanges test kitchen records with the paired browser.
Sync reuses verified [offline photos](../docs/ANDROID_CLOUDKIT_PROBE.md#offline-household-photos)
for unchanged recipes and pantry items. The first sync after upgrading
verifies older photos once. Changed records and fresh restores also
download photos again. An interrupted download leaves the
previous kitchen available offline.

After a shopping update from another device, matching unchecked items
combine by name and unit. The oldest item keeps the largest amount and
the earliest filled category and note. Checked items stay separate.
If someone checks off or renames a matching grocery during sync, the
app compares the entries again. When a merge needs an upload, both
entries may stay visible until the household confirms the change. If
a reply was lost, sync again before shopping to refresh the list.
When another cook also changed stock, Android can retry if it verifies
that the batch never saved. If the outcome is unclear, uploads stay
paused to avoid applying a stock change twice.
The [paired Pixel check](../docs/ANDROID_CLOUDKIT_PROBE.md#paired-pixel-and-browser-check)
exercises recovery with simulated Apple services.
See the [Mac owner test](../docs/ANDROID_CLOUDKIT_PROBE.md#native-pixel-and-signed-mac-owner-test)
for what has been verified against development CloudKit.

The older browser-only experiment remains separate.
The token restricted to `https://localhost:8794` fails on the HTTP page opened
by **Settings → Household → Open CloudKit test**. Use that page only to check the local
UI. Leave the Household screen before forwarding the port over USB.

For the browser-only UI check, the debug app serves four static files on IPv4 loopback port
8794 under a random path. The listener stops after two minutes or when
leaving the Household screen. Reopen the test from the app if loading fails.
Once loaded, the browser talks to Apple directly. Close the browser tab
after sign-out. The release build omits the listener, browser assets and
test entry point.

## Offline recipe and product scanning

Live preview uses CameraX 1.4.2 with the rear camera. Each scan reads the
luminance plane of the latest available frame and requires two matching
reads within 900 ms. Supported formats include EAN-8, EAN-13, UPC-A,
UPC-E, ITF-14 and numeric Code 128. QR codes are ignored.
Barcode decoding uses ZXing Core 3.5.3. The app includes the Apache 2.0
license and notices in the same assets directory as the English OCR model.

Recognition uses [Tesseract4Android 4.9.0](https://github.com/adaptech-cz/Tesseract4Android/tree/4.9.0)
from a Gradle repository restricted to that library group. The app bundles
the [English model](https://github.com/tesseract-ocr/tessdata_fast/blob/87416418657359cb625c412a48b6e1d6d41c29bd/eng.traineddata)
from tessdata_fast. Its SHA-256 is
`7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2`.
The model and notices are under `app/src/main/assets/tessdata/`.
This software is based in part on the work of the Independent JPEG Group.
