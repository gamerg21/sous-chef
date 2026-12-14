package com.georgevina.souschef

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Place { Pantry, Fridge, Freezer }

data class Food(
    val id: String = newId(),
    val name: String,
    val quantity: BigDecimal = BigDecimal.ONE,
    val unit: String = "each",
    val place: Place = Place.Pantry,
    val expires: LocalDate? = null,
    val shopping: Boolean = false,
    val checked: Boolean = false,
    val recipeId: String? = null,
    val unspecified: Boolean = false,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val brand: String = "",
    val category: String = "",
    val barcode: String = "",
    val source: String = if (recipeId == null) "manual" else "from-recipe",
    val photo: String? = null,
    // Preserve the original UTF-8 JSON, including unrecognized iOS fields.
    val nutritionJSON: String? = null,
    val foodFactsJSON: String? = null,
) {
    val amount: String get() = if (unspecified) unit else (quantity.stripTrailingZeros().toPlainString() + " " + unit).trim()
    fun asPurchase() = copy(id = newId(), category = category.ifBlank { Aisles.guess(name).orEmpty() },
        photo = null, nutritionJSON = null, foodFactsJSON = null, shopping = true, expires = null, checked = false,
        quantity = if (quantity.signum() > 0) quantity else BigDecimal.ONE, createdAt = System.currentTimeMillis())
}

internal fun SQLiteDatabase.foodRows(): List<Food> = rawQuery(
    """SELECT id,name,quantity,unit,place,expires,shopping,checked,recipeId,unspecified,note,createdAt,brand,category,barcode,source,photo,nutritionJSON,foodFactsJSON FROM food
       ORDER BY checked, expires IS NULL, expires, name COLLATE NOCASE, id""", null
).use { cursor ->
    buildList {
        while (cursor.moveToNext()) add(Food(
            cursor.getString(0), cursor.getString(1), cursor.getString(2).toBigDecimal(),
            cursor.getString(3), Place.valueOf(cursor.getString(4)),
            cursor.getString(5)?.let(LocalDate::parse), cursor.getInt(6) == 1, cursor.getInt(7) == 1,
            cursor.getString(8), cursor.getInt(9) == 1, cursor.getString(10), cursor.getLong(11),
            cursor.getString(12), cursor.getString(13), cursor.getString(14), cursor.getString(15), cursor.getString(16),
            cursor.getString(17), cursor.getString(18)
        ))
    }
}

// Store decimal quantities as text so repeated additions do not accumulate rounding errors.
internal class KitchenStore(context: Context, val source: KitchenSource? = null,
                            val deletions: DeletionHistory = DeletionHistory(source)) :
    SQLiteOpenHelper(context, source?.database ?: "kitchen.db", null, 17) {
    val household get() = source as? HouseholdKey
    private val cacheSelection by lazy { KitchenSelection(context) }
    fun canRestore(copy: OfflineKitchen) = household?.let { cacheSelection.canRestore(copy, it) } == true
    fun isDetached() = household?.let { cacheSelection.detached(it) } == true
    val scopeId get() = source?.database ?: "local"

    val photos by lazy { Photos(writableDatabase) }
    internal val planner by lazy { CookingPlanner(IngredientMatch(context.assets)) }

    override fun onCreate(db: SQLiteDatabase) {
        db.createRecipeTable()
        db.createCookTable()
        db.execSQL("""CREATE TABLE food (
            id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, quantity TEXT NOT NULL,
            unit TEXT NOT NULL, place TEXT NOT NULL, expires TEXT,
            shopping INTEGER NOT NULL, checked INTEGER NOT NULL,
            recipeId TEXT, unspecified INTEGER NOT NULL DEFAULT 0,
            CHECK (shopping = 1 OR checked = 0)
        )""")
        db.addMealPlanning()
        db.addHouseholdRecords()
        db.addPhotos()
        db.addCookTimers()
        db.addRecipeInbox()
        db.addCommunityLinks()
        db.addFoodLabels()
        db.addCommunityUpdates()
        db.addHouseholdImports()
        db.addServerRecords()
        db.addServerWrites()
        db.addServerCookToken()
        db.addServerImports()
        db.addSyncGroups()
        db.addCloudStatus()
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE food ADD COLUMN recipeId TEXT")
            db.execSQL("ALTER TABLE food ADD COLUMN unspecified INTEGER NOT NULL DEFAULT 0")
            db.createRecipeTable()
            db.createCookTable()
        }
        if (oldVersion < 3) db.addMealPlanning()
        if (oldVersion < 4) db.addHouseholdRecords()
        if (oldVersion < 5) db.addPhotos()
        if (oldVersion < 6) db.addCookTimers()
        if (oldVersion < 7) db.addRecipeInbox()
        if (oldVersion < 8) db.addCommunityLinks()
        if (oldVersion < 9) db.addFoodLabels()
        if (oldVersion < 10) db.addCommunityUpdates()
        if (oldVersion < 11) db.addHouseholdImports()
        if (oldVersion < 12) db.addServerRecords()
        if (oldVersion < 13) db.addServerWrites()
        if (oldVersion < 14) db.addServerCookToken()
        if (oldVersion < 15) db.addServerImports()
        if (oldVersion < 16) db.addSyncGroups(upgrade = source != null)
        if (oldVersion < 17) db.addCloudStatus()
    }

    private fun SQLiteDatabase.addFoodLabels() {
        execSQL("ALTER TABLE food ADD COLUMN nutritionJSON TEXT")
        execSQL("ALTER TABLE food ADD COLUMN foodFactsJSON TEXT")
    }

    fun items(): List<Food> = readableDatabase.foodRows()

    fun save(item: Food) {
        require(item.name.isNotBlank() && item.quantity.signum() >= 0)
        if (item.shopping) require(item.quantity.signum() > 0)
        else require(item.unit.isNotBlank() && !item.unspecified)
        val values = ContentValues().apply {
            put("id", item.id)
            put("name", item.name.trim())
            put("quantity", item.quantity.toPlainString())
            put("unit", item.unit.trim())
            put("place", item.place.name)
            put("expires", item.expires?.toString())
            put("shopping", item.shopping)
            put("checked", item.checked)
            put("recipeId", item.recipeId)
            put("unspecified", item.unspecified)
            put("note", item.note)
            put("createdAt", item.createdAt)
            put("brand", item.brand)
            put("category", item.category)
            put("barcode", item.barcode)
            put("source", item.source)
            put("photo", item.photo)
            put("nutritionJSON", item.nutritionJSON)
            put("foodFactsJSON", item.foodFactsJSON)
        }
        writableDatabase.replaceOrThrow("food", null, values)
    }

    fun remove(item: Food) {
        if (household != null && !item.shopping) writableDatabase.clearConsumption(item.id)
        writableDatabase.delete("food", "id = ?", arrayOf(item.id))
    }

    // Re-read inside the transaction. A repeated tap can't stock a purchase twice.
    // Like iOS, refill only an empty placeholder. Existing stock stays a separate lot.
    fun putAway(review: List<Purchase>? = null) {
        writableDatabase.transaction {
            val all = items()
            val stock = all.filterNot { it.shopping }.toMutableList()
            val checked = all.filter { it.shopping && it.checked }
            val purchases = if (review == null) checked else {
                val byId = review.associateBy { it.id }
                if (byId.size != review.size || byId.keys != checked.map { it.id }.toSet())
                    throw CartChanged()
                checked.map { byId.getValue(it.id).stock(it, scopeId) }
            }
            for (purchase in purchases) {
                val unit = purchase.unit.ifBlank { "each" }
                val placeholder = RefillMatch.placeholder(stock, purchase.copy(unit = unit))
                if (placeholder != null) {
                    val filled = placeholder.copy(quantity = purchase.quantity, unit = unit,
                        place = purchase.place, expires = purchase.expires,
                        category = placeholder.category.ifBlank { purchase.category })
                    stock[stock.indexOf(placeholder)] = filled
                    save(filled)
                    linkEdits(listOf(purchase.id, filled.id), purchase = true)
                    remove(purchase)
                    continue
                }
                val stocked = purchase.copy(id = newId(), shopping = false, checked = false,
                    unit = unit, recipeId = null, unspecified = false, source = "manual",
                    note = MealPlanner.withoutPlanNote(purchase.note), createdAt = System.currentTimeMillis())
                save(stocked)
                linkEdits(listOf(purchase.id, stocked.id), purchase = true)
                remove(purchase)
            }
        }
    }
}

data class KitchenState(
    val items: List<Food> = emptyList(),
    val recipes: List<Recipe> = emptyList(),
    val plans: Map<String, CookingPlan> = emptyMap(),
    val session: CookSession? = null,
    val meals: List<PlannedMeal> = emptyList(),
    val outcomes: List<PantryOutcome> = emptyList(),
    val busy: Boolean = false,
    val error: Boolean = false,
    val placement: Placement? = null,
    val selected: String = "local",
    val offline: Boolean = false,
    val pending: Int = 0,
    val awaitingReceipt: Boolean = false,
    val checkoutPending: Boolean = false,
    val amountPending: Boolean = false,
    val recipePending: Boolean = false,
    val serverName: String? = null,
    val serverCook: ServerCookState = ServerCookState.None,
    val householdNotice: String? = null,
    val people: List<HouseholdPerson>? = null,
    val syncStatus: String? = null,
    val cloudSyncedAt: Long? = null,
    val syncing: Boolean = false,
    val managingHousehold: Boolean = false,
    val sharedRecipe: SharedRecipe? = null,
    val copies: Map<Pair<String, String>, CommunityCopy> = emptyMap(),
    val serverRecipes: Map<String, String> = emptyMap(),
    val deletion: DeleteNotice? = null,
)

// Settings opens a short-lived reader. Drain it before deleting a revoked
// cache without holding the widget lock while waiting on a SQLite writer.
private val overviewReaders = Any()

// The selected kitchen owns the device-wide shortcuts, alerts and widgets.
// A separately opened kitchen must never publish over those surfaces.
internal class KitchenEffects(
    val shortcuts: () -> Unit,
    val timers: () -> Unit,
    val expiry: () -> Unit,
    val widgets: () -> Unit,
) {
    constructor(app: Application) : this({ KitchenShortcuts.register(app) }, { TimerAlerts.sync(app) },
        { ExpiryAlerts.sync(app) }, { KitchenWidgets.refresh(app) })
}

class Kitchen internal constructor(
    application: Application,
    private val companionServer: CompanionServer,
    private val effects: KitchenEffects = KitchenEffects(application),
    initialSource: KitchenSource? = runCatching { KitchenSelection(application).current() }.getOrNull(),
    private val manageJobs: Boolean = false,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, CompanionServer(application), manageJobs = true)

    internal val requestedTimer = androidx.compose.runtime.mutableStateOf<TimerTarget?>(null)
    internal val invitation = androidx.compose.runtime.mutableStateOf<KitchenInvitation?>(null)
    internal val navigation = androidx.compose.runtime.mutableStateOf<KitchenRequest?>(null)

    private val delivery = CommunityDelivery()
    internal val linkedRecipe = androidx.compose.runtime.mutableStateOf<KitchenRequest?>(null)

    internal fun navigate(request: KitchenRequest) {
        val current = state.value
        // An old notification or widget must not displace a deferred
        // request for this kitchen. Check again when the UI consumes it.
        if (request.kitchen != null && request.kitchen != store.scopeId) return
        if (request.destination == KitchenLink.Cooking && current.session?.showing == true) return
        // Scope deferred searches to the kitchen selected at delivery, including
        // a cold start when SQLite is still loading. Never carry them across accounts.
        if (request.feature != null || request.publication != null) {
            if (current.syncing) return
            val scoped = request.copy(kitchen = store.scopeId)
            if (request.publication != null && !delivery.accept(scoped, android.os.SystemClock.elapsedRealtime())) return
            navigation.value = scoped
        } else navigation.value = request
    }

    // Keep uncommitted incoming intents through activity recreation. Once
    // accepted, the kitchen's SQLite inbox owns the text until review.
    internal val incomingRecipes = androidx.compose.runtime.mutableStateListOf<IncomingRecipe>()
    internal val requestedReview = androidx.compose.runtime.mutableStateOf<String?>(null)
    internal val shareRoute = androidx.compose.runtime.mutableStateOf<ShareRoute?>(null)
    internal val publicationOpen = androidx.compose.runtime.mutableStateOf(false)

    internal fun queueShare(text: String): Boolean {
        val current = state.value
        val input = IncomingRecipe(if (current.placement == null) store.scopeId else current.selected, text)
        if (input in incomingRecipes) return true
        if (incomingRecipes.size >= 12) return false
        incomingRecipes.add(input)
        return true
    }

    internal val setup = FirstLaunch(application)
    internal val ideaHistory = IdeaHistory()
    internal val community by lazy {
        CommunityAccount(communityConfig, CommunityVault(application), viewModelScope)
    }
    internal val communityConfig = CommunityConfig(application)
    internal val updates by lazy {
        CommunityUpdates(viewModelScope, communityConfig, { state.value },
            { origin -> CommunityClient(origin, application.cacheDir) }) { update, detail, done ->
            if (state.value.busy) done(false)
            else change({ done(true) }, onFailure = { done(false) }) { resolveUpdate(update, detail) }
        }
    }
    internal val undo = UndoPreferences(application)
    private val selection = KitchenSelection(application)
    private var store = KitchenStore(application, initialSource)
    private var connection: HouseholdConnection? = null
    private val mutable = MutableStateFlow(KitchenState())
    val state = mutable.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) { effects.shortcuts() }
        val previous = if (manageJobs) ServerJobs.attach(this) else null
        change(waitFor = previous) {
            // Only restore a session with meaningful progress. A completed
            // pantry update must never become another editable cook on launch.
            if (cookSession()?.keep != true) updateSession(null)
        }
    }

    internal fun refreshExpiry() {
        viewModelScope.launch(Dispatchers.IO) {
            effects.expiry()
            effects.widgets()
        }
    }

    internal fun refreshTimers() {
        refreshExpiry()
        val current = mutable.value.session
        if (current != null && !current.showing && !current.active(System.currentTimeMillis())) session(null)
        else viewModelScope.launch(Dispatchers.IO) { effects.timers() }
    }

    internal fun preview(recipe: Recipe, scale: Double, items: List<Food>) =
        store.planner.plan(recipe.ingredients, items, scale)

    internal fun applyPlan(scope: String, recipe: Recipe, scale: Double, preview: CookingPlan,
                           finishing: CookReview? = null, done: (Int) -> Unit) {
        val rules = state.value.placement ?: return
        if (!inKitchen(scope) || finishing != null && state.value.session != finishing.session) return
        var changes = 0
        val message = if (finishing == null) "The recipe or pantry changed. Review the latest shopping needs."
            else "The kitchen changed while you were cooking. Review the latest meal and ingredients. This attempt didn’t deduct anything."
        change({ done(changes) }, staleMessage = message) {
            changes = this.applyPlan(recipe, scale, preview, cook = finishing != null,
                addMissing = finishing?.session?.addMissing ?: true, placement = rules, keepResult = finishing != null, expected = finishing)
        }
    }

    fun session(next: CookSession?, reviewed: KitchenState = state.value) {
        if (!inKitchen(reviewed.selected) || state.value.session != reviewed.session) return
        change(sessionOnly = true, staleMessage = "Cooking changed. Check your current recipe, meal and timers.") {
            saveCookProgress(reviewed, next)
        }
    }

    internal fun progress(expected: CookSession, next: CookSession) {
        val current = state.value
        // Use the exact UI snapshot, even when a different kitchen happens
        // to have an equal restored session.
        if (current.session === expected) session(next, current)
    }

    // New plans and edits have different preconditions. A deleted meal
    // must never be treated as a request to add one.
    internal fun commitMeal(scope: String, before: PlannedMeal?, draft: PlannedMeal,
                            decision: MealDecision? = null, recipeWasMissing: Boolean = false,
                            conflict: (() -> Unit)? = null,
                            done: (PlannedMeal) -> Unit = {}) {
        var saved: PlannedMeal? = null
        mealChange(scope, conflict, { saved?.let(done) }) {
            saved = saveReviewedMeal(scope, before, draft, decision, recipeWasMissing)
        }
    }

    internal fun removeMeal(scope: String, meal: PlannedMeal, done: () -> Unit) =
        mealChange(scope, null, {
            mutable.value.deletion?.let(undo::announce)
            done()
        }) { deleteMeal(meal) }

    private fun mealChange(scope: String, conflict: (() -> Unit)?, done: () -> Unit,
                           write: KitchenStore.() -> Unit) {
        if (scope != mutable.value.selected || scope != store.scopeId) return
        var stale: MealChanged? = null
        change({
            val issue = stale
            when {
                issue == null -> done()
                issue.reviewable && conflict != null -> conflict()
                else -> mutable.value = mutable.value.copy(householdNotice =
                    "The meal or recipe changed. Check the latest plan before trying again.")
            }
        }) {
            try {
                write()
            } catch (changed: MealChanged) {
                stale = changed
            }
        }
    }

    internal fun dropPlan(source: PlanSource, target: PlanTarget, selected: String, done: (PlannedMeal?) -> Unit) {
        if (mutable.value.selected != selected) return
        var saved: PlannedMeal? = null
        change({ done(saved) }) {
            if (scopeId == selected) saved = dropPlan(source, target)
        }
    }

    internal fun week(start: LocalDate, state: KitchenState) =
        MealPlanner.shortages(start, state.meals, state.recipes, state.items, store.planner)

    internal fun shopWeek(start: LocalDate, selected: String, done: (WeekShopResult) -> Unit) {
        val snapshot = mutable.value
        if (snapshot.selected != selected) return
        val rules = snapshot.placement ?: return
        var result: WeekShopResult? = null
        change({ result?.let(done) }) {
            if (scopeId == selected) result = addWeek(start, rules)
        }
    }

    fun reload() = change {}
    internal fun updateAisles(review: AisleReview, done: () -> Unit, failed: () -> Unit) {
        val before = mutable.value
        val rules = before.placement ?: return failed()
        if (before.busy || before.error || before.selected != review.kitchen) return failed()
        change(done, onFailure = failed) { applyAisles(review, rules) }
    }

    internal fun applyReview(review: KitchenReview, done: () -> Unit, failed: () -> Unit) {
        val rules = mutable.value.placement
        if (rules == null || mutable.value.busy) return failed()
        change(done, onFailure = failed) { applyAction(review, rules) }
    }
    // A successful open request can already have been merged into an older
    // household row when Shopping returns. Keep its receipt across tab changes.
    internal var lastQuickAdd: String? = null
        private set

    internal fun quickAdd(scope: String, row: Food): Boolean {
        val current = mutable.value
        if (current.busy || current.error || current.selected != scope || store.scopeId != scope) return false
        save(row) { lastQuickAdd = row.id }
        return true
    }

    fun save(item: Food, wasted: Boolean? = null, done: () -> Unit = {}) = change(done) {
        saveEdit(item, wasted)
    }
    private fun foodChange(scope: String, photo: String? = null, done: () -> Unit = {},
                           changed: (() -> Unit)? = null, write: KitchenStore.() -> Unit) {
        if (scope != mutable.value.selected || scope != store.scopeId) return
        var stale = false
        change({
            if (!stale) done()
            else if (changed != null) changed()
            else mutable.value = mutable.value.copy(householdNotice =
                "This item changed. Check the latest list before trying again.")
        }) {
            try {
                write()
            } catch (_: FoodChanged) {
                // Reload after rollback so the editor can compare the live
                // household item with the draft without reporting a disk error.
                photos.retainDraft(photo)
                stale = true
            }
        }
    }

    internal fun commitFood(scope: String, before: FoodReview?, draft: Food, wasted: Boolean?,
                            decision: FoodDecision?, changed: (() -> Unit)?, done: () -> Unit) =
        foodChange(scope, draft.photo, done, changed) {
            saveReviewedFood(scope, before, draft, wasted, decision)
        }

    internal fun adjustStock(scope: String, before: Food, next: Food, wasted: Boolean? = null) =
        foodChange(scope) { saveReviewedFood(scope, FoodReview(scope, before), next, wasted) }

    internal fun markBought(scope: String, row: Food) = foodChange(scope) { this.markBought(scope, row) }

    internal fun addToList(scope: String, row: Food) {
        val rules = mutable.value.placement ?: return
        foodChange(scope) { this.addToList(scope, row, rules) }
    }

    internal fun copyToList(scope: String, row: Food, done: () -> Unit = {}) =
        foodChange(scope, done = done) { this.copyToList(scope, row) }

    fun delete(item: Food, scope: String = mutable.value.selected, done: () -> Unit = {}) =
        removeFoods(listOf(item), null, scope, done)

    internal fun removeFoods(rows: List<Food>, name: String?, scope: String, done: () -> Unit) {
        if (rows.isNotEmpty()) foodChange(scope, done = {
            mutable.value.deletion?.let(undo::announce)
            done()
        }) { deleteFood(rows, name) }
    }

    internal fun undoDelete(notice: DeleteNotice) {
        if (notice != mutable.value.deletion || mutable.value.busy) return
        change({ undo.dismiss() }) { deletions.undo(this, notice) }
    }

    internal fun decideRecipe(review: RecipeReview, choice: RecipeChoice, done: (Boolean) -> Unit) {
        val current = mutable.value
        if (current.busy || current.selected != review.scope || current.awaitingReceipt ||
            current.error || current.offline || current.checkoutPending || current.amountPending || !current.recipePending ||
            serverStatus.value.syncing || current.serverCook != ServerCookState.None) {
            done(false)
            return
        }
        change({
            if (!mutable.value.recipePending && serverStatus.value.message == RECIPE_NOTICE)
                serverStatus.value = serverStatus.value.copy(message = null, needsAttention = false)
            if (!mutable.value.recipePending && mutable.value.serverName != null && serverStatus.value.automatic)
                autoSync.edited(review.scope)
            done(true)
        }, onFailure = { done(false) },
            staleMessage = "Recipe changed. Review the latest versions again.") { resolveRecipe(review, choice) }
    }

    internal fun decideAmount(review: AmountReview, keepMine: Boolean, done: (Boolean) -> Unit) {
        val current = mutable.value
        if (current.busy || current.selected != review.scope || current.awaitingReceipt ||
            current.error || current.offline || current.checkoutPending || !current.amountPending ||
            serverStatus.value.syncing || current.serverCook != ServerCookState.None) {
            done(false)
            return
        }
        change({
            if (!mutable.value.amountPending && serverStatus.value.message == AMOUNT_NOTICE)
                serverStatus.value = serverStatus.value.copy(message = null, needsAttention = false)
            if (!mutable.value.amountPending && !mutable.value.recipePending && mutable.value.serverName != null && serverStatus.value.automatic)
                autoSync.edited(review.scope)
            done(true)
        }, onFailure = { done(false) }) { resolveAmount(review, keepMine) }
    }

    internal fun decideCheckout(review: CheckoutReview, choice: CheckoutChoice, done: (Boolean) -> Unit) {
        val before = mutable.value
        val rules = before.placement
        if (rules == null || before.busy || before.offline || !before.checkoutPending ||
            before.selected != review.scope || serverStatus.value.syncing || before.awaitingReceipt ||
            before.serverCook != ServerCookState.None || before.error) {
            done(false)
            return
        }
        change({
            if (!mutable.value.checkoutPending && serverStatus.value.message == CHECKOUT_NOTICE)
                serverStatus.value = serverStatus.value.copy(message = null, needsAttention = false)
            if (!mutable.value.checkoutPending && !mutable.value.amountPending && !mutable.value.recipePending &&
                mutable.value.serverName != null && serverStatus.value.automatic)
                autoSync.edited(review.scope)
            done(true)
        }, onFailure = { done(false) }) { resolveCheckout(review, choice, rules) }
    }

    internal fun putAway(review: List<Purchase>, done: () -> Unit) {
        var saved = false
        change({ if (saved) done() }) {
            try {
                putAway(review)
                saved = true
            } catch (_: CartChanged) {
                // The transaction rolled back. Reload the cart and keep the
                // review open so unchanged drafts can still be used.
            }
        }
    }
    internal fun commitRecipe(scope: String, before: Recipe?, recipe: Recipe, done: () -> Unit) {
        if (scope != mutable.value.selected || scope != store.scopeId) return
        var saved = false
        change({ if (saved) done() }) {
            try {
                saveRecipeEdit(before, recipe.copy(updatedAt = System.currentTimeMillis()))
                saved = true
            } catch (stale: StalePlan) {
                if (before == null || before.id != recipe.id) throw stale
                // Reload the household after rollback. The editor keeps its
                // original snapshot and can offer to save a separate copy.
                photos.retainDraft(recipe.photo)
            }
        }
    }

    internal fun favorite(scope: String, recipeId: String, selected: Boolean) {
        if (!inKitchen(scope)) return
        change(staleMessage = "This recipe was removed. Check the latest recipe list.") {
            writableDatabase.transaction {
                val latest = storedRecipe(recipeId) ?: throw StalePlan()
                if (latest.favorited != selected)
                    this@change.saveRecipe(latest.copy(favorited = selected, updatedAt = System.currentTimeMillis()))
            }
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun saveRecipe(recipe: Recipe, onSuccess: () -> Unit = {}) = change(onSuccess) {
        writableDatabase.transaction {
            photos.attach(recipe.photo)
            this@change.saveRecipe(recipe.copy(updatedAt = System.currentTimeMillis()))
        }
    }
    internal fun serverCommunity(selected: String): ServerCommunity? {
        val status = serverStatus.value
        val host = status.host ?: return null
        val email = status.email ?: return null
        val home = status.selected ?: return null
        val key = serverKey(host, email, home)
        if (status.damaged || key.database != selected || store.source != key) return null
        return ServerCommunity(key, home, host, email, current = {
            val live = serverStatus.value
            !live.damaged && live.host == host && live.email == email && live.selected?.id == home.id &&
                state.value.selected == selected
        }) { companionServer.checkedWriter(key, home) }
    }

    internal val serverPublishing by lazy { ServerPublishing(viewModelScope, communityConfig) }

    internal val serverUpdates by lazy {
        ServerUpdates(viewModelScope, communityConfig, { state.value }, ::serverCommunity) { server, update, replace ->
            withServerCopy(server) { db, rules -> server.resolve(db, rules, update, replace) }
        }
    }

    // Serialize changes to a shared copy with editing, cooking and sync.
    private suspend fun <T> withServerCopy(server: ServerCommunity,
                                          action: suspend (KitchenStore, Placement) -> T): T {
        val before = mutable.value
        val rules = before.placement
        val status = serverStatus.value
        if (before.error || before.busy || rules == null || status.syncing || status.importReview != null ||
            before.selected != server.key.database || before.sharedRecipe != null || before.session?.keep == true)
            throw CommunityProblem("Finish cooking, importing or syncing before changing this recipe.")
        mutable.value = before.copy(busy = true)
        try {
            val result = action(store, rules)
            val (after, refreshed) = withContext(Dispatchers.IO) {
                val next = load(store, rules)
                effects.widgets()
                if (before.items != next.items) effects.expiry()
                next to store.lastServerRefresh()
            }
            mutable.value = after
            serverStatus.value = status.copy(refreshed = refreshed)
            return result
        } finally {
            if (mutable.value.busy) mutable.value = before
        }
    }

    internal fun saveFromServer(server: ServerCommunity, detail: PublishedRecipe, open: (String) -> Unit,
                                retry: String? = null, uncertain: (String) -> Unit = {},
                                failure: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val id = withServerCopy(server) { db, rules -> server.save(db, rules, detail, retry) }
                open(id)
            } catch (e: UnconfirmedCopy) {
                uncertain(e.attempt)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                failure((e as? CommunityProblem)?.reason ?:
                    "Couldn’t confirm the saved copy. Try again to check the server before saving.")
            }
        }
    }

    internal fun savePublication(detail: PublishedRecipe, client: CommunityClient, open: (String) -> Unit) {
        if (client.origin != detail.origin || communityConfig.origin != detail.origin) return
        val existing = state.value.copies[detail.origin to detail.listing.id]
        if (existing != null) { open(existing.recipe); return }
        var id = ""
        change({
            // The kitchen transaction has finished. A lost acknowledgement
            // does not undo the local save or keep the recipe from opening.
            viewModelScope.launch(Dispatchers.IO) {
                try { client.countSave(detail.listing.id, communityConfig) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { /* Best effort, no queued writes. */ }
            }
            open(id)
        }) { id = copyPublication(detail) }
    }

    // These network reads never change the kitchen. A draft enters the
    // usual local import transaction only when the editor confirms Save.
    private fun ideaHome(selected: String): Pair<ServerKey, ServerHome> {
        val key = store.source as? ServerKey
        val home = serverStatus.value.selected
        if (key == null || key.database != selected || mutable.value.selected != selected ||
            home == null || serverStatus.value.host == null)
            throw ServerIssue("Connect a server kitchen in Settings to suggest a recipe.")
        return key to home
    }

    internal suspend fun previewIdea(selected: String): IdeaPreview {
        val (key, home) = ideaHome(selected)
        return withContext(Dispatchers.IO) { companionServer.previewIdea(key, home) }
    }

    internal suspend fun generateIdea(review: IdeaPreview, preferences: String): Recipe {
        val selected = review.key.database
        val (_, home) = ideaHome(selected)
        require(home.id == review.home.id)
        val draft = withContext(Dispatchers.IO) { companionServer.generateIdea(review, preferences) }
        require(ideaHome(selected).second.id == home.id)
        return draft
    }

    private fun inKitchen(scope: String) = scope == state.value.selected && scope == store.scopeId

    internal fun saveImport(scope: String, recipe: Recipe, sharedId: String?, onSuccess: () -> Unit) {
        if (inKitchen(scope)) change(onSuccess) { importRecipe(recipe, sharedId) }
    }

    internal fun discardShare(scope: String, id: String) {
        if (inKitchen(scope)) change { finishImport(id) }
    }

    internal fun acceptShare(input: IncomingRecipe, message: (String) -> Unit) {
        if (state.value.busy || incomingRecipes.firstOrNull() != input) return
        if (!inKitchen(input.kitchen)) {
            incomingRecipes.remove(input)
            message("Kitchen changed. Share the recipe again in the intended kitchen.")
            return
        }
        var accepted = false
        change({
            incomingRecipes.remove(input)
            if (!accepted) message("Review your pending recipes before sharing more.")
        }) { accepted = enqueueRecipe(input.text) }
    }

    internal fun routeShare(scope: String, input: SharedRecipe) {
        if (!inKitchen(scope) || state.value.sharedRecipe != input) return
        var saved: String? = null
        change({
            if (saved != null || state.value.sharedRecipe == input)
                shareRoute.value = ShareRoute(scope, input.id, saved)
        }) { saved = resolveShare(input) }
    }

    fun removeRecipe(recipe: Recipe, scope: String = state.value.selected, onSuccess: () -> Unit) {
        if (!inKitchen(scope)) return
        change({
            mutable.value.deletion?.let(undo::announce)
            onSuccess()
        }, staleMessage = "The recipe changed. Review the latest version before deleting it.") {
            deleteRecipe(recipe)
        }
    }

    internal val backupReview = androidx.compose.runtime.mutableStateOf<RecipeBackupReview?>(null)
    internal val backupStatus = androidx.compose.runtime.mutableStateOf<Pair<String, String>?>(null)

    private var backupGeneration = 0

    internal fun discardBackup() {
        backupGeneration++
        backupReview.value?.close()
        backupReview.value = null
    }

    internal fun previewBackup(scope: String, open: () -> java.io.InputStream) =
        backupFile(scope, "Reading recipes…", "Couldn’t read this file. Choose a Sous Chef JSON backup within the size limits.") {
            RecipeBackup.review(scope, open(), getApplication<Application>().cacheDir) to null
        }

    private var preparedExport: RecipeExport? = null

    internal fun cancelExport(id: String?) {
        if (id != null && preparedExport?.id == id) {
            preparedExport?.close()
            preparedExport = null
        }
    }

    // Freeze the selected kitchen before opening Files or the share sheet.
    // A later edit must never add private notes to an earlier request.
    internal suspend fun prepareExport(scope: String, expected: List<Recipe>): RecipeExport? {
        val before = mutable.value
        if (before.busy || before.error || before.placement == null || before.recipes.isEmpty() ||
            backupReview.value != null || before.backupScope != scope || store.backupScope != scope) return null
        if (expected != before.recipes) {
            backupStatus.value = scope to "Recipes changed. Review them and try again."
            return null
        }
        mutable.value = before.copy(busy = true)
        backupStatus.value = scope to "Preparing backup…"
        var result: RecipeExport? = null
        try {
            withContext(Dispatchers.IO) {
                result = RecipeExport.create(getApplication(), scope, before.recipes, store.photos::read)
            }
            preparedExport?.close()
            preparedExport = result
            result = null
            backupStatus.value = null
            return preparedExport
        } catch (e: kotlinx.coroutines.CancellationException) {
            backupStatus.value = null
            throw e
        } catch (_: Exception) {
            backupStatus.value = scope to "Couldn’t prepare the backup. Check storage and try again."
            return null
        } finally {
            result?.close()
            mutable.value = before
        }
    }

    internal fun takeExport(scope: String, id: String?): RecipeExport? {
        val export = preparedExport?.takeIf { it.id == id } ?: return null
        preparedExport = null
        if (scope == export.scope && scope == mutable.value.backupScope && scope == store.backupScope)
            return export
        export.close()
        return null
    }

    internal fun exportBackup(scope: String, id: String?, open: () -> java.io.OutputStream) {
        val export = takeExport(scope, id)
        if (export == null) {
            backupStatus.value = scope to "Backup expired. Export recipes again."
            return
        }
        if (mutable.value.busy || mutable.value.error || backupReview.value != null) {
            export.close()
            return
        }
        backupFile(scope, "Exporting recipes…", "Export failed. Delete any incomplete file and choose a new location.") {
            export.use { it.save(open) }
            null to ("Exported ${recipeCount(export.count)}." + export.warning)
        }
    }

    // Serialize file access with kitchen switches. Returning from a system
    // picker must never redirect a backup to a newly selected household.
    private fun backupFile(scope: String, progress: String, failure: String,
                           operation: () -> Pair<RecipeBackupReview?, String?>) {
        val before = mutable.value
        if (before.busy || before.error || before.placement == null || backupReview.value != null ||
            before.backupScope != scope || store.backupScope != scope) return
        mutable.value = before.copy(busy = true)
        val generation = backupGeneration
        backupStatus.value = scope to progress
        viewModelScope.launch {
            var pending: RecipeBackupReview? = null
            try {
                val message = withContext(Dispatchers.IO) {
                    val (review, text) = operation()
                    pending = review
                    text
                }
                if (generation == backupGeneration) {
                    backupReview.value = pending
                    pending = null
                }
                backupStatus.value = message?.let { scope to it }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                backupStatus.value = scope to failure
            } finally {
                pending?.close()
                mutable.value = before
            }
        }
    }

    internal fun importBackup(review: RecipeBackupReview) {
        val before = mutable.value
        if (review !== backupReview.value || review.count == 0 || before.error || before.busy ||
            store.backupScope != review.scope || before.backupScope != review.scope) return
        backupReview.value = null
        backupStatus.value = review.scope to "Saving recipes…"
        change({
            backupStatus.value = review.scope to "Imported ${recipeCount(review.count)}."
        }, onFailure = {
            backupStatus.value = review.scope to "Couldn’t finish importing. Check your kitchen before trying again."
        }) {
            try {
                review.use { it.applyTo(this) }
            } catch (_: Exception) {
                throw android.database.SQLException("Backup import failed")
            }
        }
    }

    private fun change(onSuccess: () -> Unit = {}, sessionOnly: Boolean = false,
                       onFailure: (() -> Unit)? = null, staleMessage: String? = null,
                       waitFor: kotlinx.coroutines.Job? = null,
                       operation: KitchenStore.() -> Unit) {
        val before = mutable.value
        if (before.busy) return
        mutable.value = before.copy(busy = true)
        viewModelScope.launch {
            var stale = false
            try {
                waitFor?.join()
                mutable.value = withContext(Dispatchers.IO) {
                    val rules = before.placement ?: Placement(getApplication<Application>().assets)
                    try {
                        store.operation()
                    } catch (conflict: StalePlan) {
                        if (staleMessage == null) throw conflict
                        stale = true
                    }
                    val after = when {
                        stale -> load(store, rules).copy(householdNotice = staleMessage)
                        sessionOnly && !before.error -> before.copy(session = store.cookSession())
                        else -> load(store, rules)
                    }
                    if (before.placement == null || before.session?.timers != after.session?.timers ||
                        (after.session?.timers?.isNotEmpty() == true && before.recipes != after.recipes))
                        effects.timers()
                    if (before.items != after.items) effects.expiry()
                    if (before.placement == null || before.items != after.items ||
                        before.recipes != after.recipes || before.meals != after.meals) {
                        effects.widgets()
                    }
                    after
                }
                val saved = mutable.value
                if (!stale && saved.serverName != null && before.placement != null &&
                    (before.items != saved.items || before.recipes != saved.recipes ||
                        before.meals != saved.meals || before.outcomes != saved.outcomes))
                    autoSync.edited(saved.selected)
                if (!stale) onSuccess()
            } catch (_: org.json.JSONException) {
                mutable.value = before.copy(busy = false, error = onFailure == null)
                onFailure?.invoke()
            } catch (_: android.database.SQLException) {
                mutable.value = before.copy(busy = false, error = onFailure == null)
                onFailure?.invoke()
            }
        }
    }

    private fun load(db: KitchenStore, rules: Placement): KitchenState {
        val items = db.items()
        val recipes = db.recipes()
        db.photos.prune(items, recipes, retained = db.deletions.photos())
        val plans = recipes.associate { it.id to db.planner.plan(it.ingredients, items) }
        val sync = db.household?.let { CloudSync(db, rules) }
        return KitchenState(items, recipes, plans, db.cookSession(), db.meals(), db.outcomes(), placement = rules,
            serverName = if (db.source is ServerKey) db.serverHome()?.name else null,
            serverCook = db.serverCookState(), serverRecipes = db.serverRecipeIds(),
            selected = db.scopeId, offline = db.source is OfflineKitchen, sharedRecipe = db.nextImport(), copies = db.communityCopies(),
            deletion = db.deletions.latest,
            people = mutable.value.takeIf { it.selected == db.household?.database }?.people,
            checkoutPending = db.checkoutReviews().isNotEmpty(),
            amountPending = db.amountReviews().isNotEmpty(),
            recipePending = db.recipeReviews().isNotEmpty(),
            cloudSyncedAt = sync?.lastConfirmed(),
            pending = sync?.pending() ?: 0, awaitingReceipt = sync?.awaitingReceipt() == true)
    }

    internal suspend fun availableHomes(scope: String, selected: ServerHome): List<ServerHome> {
        val active = store.source as? ServerKey ?: throw ServerSessionEnded()
        require(active.database == scope && serverStatus.value.selected?.id == selected.id)
        val result = withContext(Dispatchers.IO) { companionServer.availableHomes(active, selected) }
        require(store.source == active && serverStatus.value.selected?.id == selected.id)
        return result
    }

    // Compute the potentially large upload diff only while settings is open.
    internal suspend fun syncOverview(scope: String): SyncOverview? {
        val source = store.source ?: return null
        val rules = mutable.value.placement ?: return null
        if (scope != source.database || source is OfflineKitchen) return null
        val app = getApplication<Application>()
        val result = withContext(Dispatchers.IO) {
            synchronized(overviewReaders) {
                if (selection.current() != source || !app.getDatabasePath(scope).isFile) null
                else KitchenStore(app, source).use { it.syncOverview(rules) }
            }
        }
        return result.takeIf { store.source == source }
    }

    internal val serverStatus = androidx.compose.runtime.mutableStateOf(ServerStatus())

    internal val mealEditorOpen = androidx.compose.runtime.mutableStateOf(false)
    internal val autoSync = ServerAutoSync(viewModelScope) { syncAutomatically(it) }
    internal var syncScreen: String? = null
    private var stopped = false

    internal fun setStopped(value: Boolean) {
        stopped = value
        if (value && manageJobs && serverStatus.value.background)
            ServerJobs.schedule(getApplication(), enabled = true, leaving = true)
    }

    internal suspend fun syncWhileAway(): Boolean {
        val key = mutable.value.selected
        if (!stopped || syncScreen != key || !serverStatus.value.background || mutable.value.checkoutPending ||
            mutable.value.serverCook != ServerCookState.None) return false
        return syncAutomatically(key, background = true) != ServerAutoSync.Result.Done
    }

    private suspend fun syncAutomatically(key: String, background: Boolean = false): ServerAutoSync.Result {
        val before = mutable.value
        val status = serverStatus.value
        if (!status.automatic || before.checkoutPending || before.amountPending || before.recipePending ||
            key != store.scopeId || store.source !is ServerKey)
            return ServerAutoSync.Result.Done
        if (!before.canSyncServer(key) || status.syncing || status.importReview != null) return ServerAutoSync.Result.Deferred
        val rules = before.placement ?: return ServerAutoSync.Result.Deferred
        serverStatus.value = status.copy(syncing = true, message = null, needsAttention = false)
        try {
            val result = withContext(Dispatchers.IO) {
                companionServer.automatic(store, rules, background) { apply ->
                    // Only the local publish step needs the kitchen writer.
                    // A draft or a cook opened during download takes priority.
                    withContext(Dispatchers.Main.immediate) {
                        val current = mutable.value
                        val allowed = autoSync.active(key) || background && stopped && syncScreen == key
                        if (mealEditorOpen.value || !allowed || !current.canSyncServer(key)) throw ServerDeferred()
                        // Finish a started local transaction and publish the matching
                        // state even if Android stops the job during the commit.
                        withContext(kotlinx.coroutines.NonCancellable) {
                            mutable.value = current.copy(busy = true)
                            try {
                                mutable.value = withContext(Dispatchers.IO) {
                                    apply()
                                    load(store, rules)
                                }
                            } finally {
                                if (mutable.value.busy) mutable.value = current
                            }
                            refreshExpiry()
                        }
                    }
                }
            }
            serverStatus.value = result
            return ServerAutoSync.Result.Done
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: ServerDeferred) {
            serverStatus.value = status
            return ServerAutoSync.Result.Deferred
        } catch (e: Exception) {
            val restored = if (e is ServerSessionEnded) withContext(Dispatchers.IO) {
                companionServer.restore(store)
            } else status
            if (manageJobs && e is ServerSessionEnded) ServerJobs.schedule(getApplication(), false)
            val retry = e is java.io.IOException && e !is ServerIssue && e !is ServerSessionEnded
            serverStatus.value = restored.copy(needsAttention = true, message = serverError(e) +
                if (retry) " Will retry while the kitchen is open." else "")
            return if (retry) ServerAutoSync.Result.Retry else ServerAutoSync.Result.Done
        } finally {
            if (serverStatus.value.syncing) serverStatus.value = serverStatus.value.copy(syncing = false)
        }
    }

    internal fun server(command: ServerCommand) {
        val before = mutable.value
        val rules = before.placement ?: return
        if (before.busy || serverStatus.value.syncing || store.household != null || store.source is OfflineKitchen || before.selected != store.scopeId) return
        val review = serverStatus.value.importReview
        if (command == ServerCommand.CancelImport) {
            serverStatus.value = serverStatus.value.copy(importReview = null)
            return
        }
        if (command is ServerCommand.ConfirmImport) {
            if (command.expected != review || command.expected.destination != store.source) return
        } else if (review != null) return
        val importing = command == ServerCommand.ReviewImport || command is ServerCommand.ConfirmImport
        if (importing && (store.source !is ServerKey || before.error)) return
        val cooking = command is ServerCommand.Cook || command == ServerCommand.CheckCook
        if (cooking && (store.source !is ServerKey || before.session?.showing != true)) return
        val recovering = before.serverCook != ServerCookState.None &&
            (command is ServerCommand.Connect || command == ServerCommand.Disconnect ||
                command == ServerCommand.Refresh || command is ServerCommand.Open)
        // A paused cook can refresh or reauthenticate only in this exact
        // kitchen. CompanionServer checks the offline key before signing in.
        val pausedServer = store.source is ServerKey && before.session?.showing == false &&
            before.serverCook == ServerCookState.None && !before.error
        val pausedSync = pausedServer && (command == ServerCommand.Sync || command == ServerCommand.Refresh)
        val reconnect = pausedServer && command is ServerCommand.Connect && !command.create
        if (!cooking && !recovering && command != ServerCommand.Restore &&
            (before.session?.keep == true && !pausedSync && !reconnect || before.sharedRecipe != null)) {
            serverStatus.value = serverStatus.value.copy(message = "Finish cooking or reviewing a shared recipe first.")
            return
        }
        val previous = serverStatus.value
        if (importing || cooking || command == ServerCommand.Sync || command == ServerCommand.Refresh)
            serverStatus.value = previous.copy(syncing = true, message = null, needsAttention = false)
        mutable.value = before.copy(busy = true)
        viewModelScope.launch {
            var after = before
            try {
                val status = withContext(Dispatchers.IO) {
                    if (importing) {
                        val result = companionServer.importLocal(store, rules, command)
                        if (command is ServerCommand.ConfirmImport) after = load(store, rules)
                        result
                    } else if (cooking || pausedSync) {
                        val result = companionServer.cook(store, rules, command)
                        after = load(store, rules)
                        result
                    } else companionServer.run(command, store, rules) { next ->
                        val loaded = load(next, rules)
                        if (next !== store) {
                            selection.select(next.source)
                            store.close()
                            store = next
                        }
                        after = loaded
                    }
                }
                serverStatus.value = if (command is ServerCommand.Automatic)
                    status.copy(homes = previous.homes) else status
                if (after.selected != before.selected) undo.dismiss()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val restored = withContext(Dispatchers.IO) {
                    // A receipt can be durable even when the following download
                    // fails. Never show an editable pre-commit cook in that case.
                    if (importing || cooking || command is ServerCommand.Connect && store.source is ServerKey ||
                        before.serverCook != ServerCookState.None ||
                        command == ServerCommand.Sync || command == ServerCommand.Refresh)
                        after = runCatching { load(store, rules) }.getOrElse { before.copy(error = true) }
                    companionServer.restore(store)
                }
                serverStatus.value = restored.copy(message = serverError(error), needsAttention = true)
            } finally {
                mutable.value = after
            }
            if (manageJobs) {
                val current = serverStatus.value
                if (!ServerJobs.schedule(getApplication(), current.background, stopped) && current.background)
                    serverStatus.value = current.copy(needsAttention = true,
                        message = "Android couldn’t schedule background sync. Reopen this kitchen to try again.")
            }
            if (command != ServerCommand.Restore) {
                refreshExpiry()
                withContext(Dispatchers.IO) { effects.timers() }
            }
        }
    }

    internal val transferReview = androidx.compose.runtime.mutableStateOf<KitchenTransferReview?>(null)

    internal var joiningWithLocal = false
        private set

    internal fun transferKitchen(expected: KitchenTransferReview? = null, joining: Boolean = false,
                                 offline: OfflineKitchen? = expected?.offline) {
        val before = mutable.value
        val rules = before.placement ?: return
        val key = store.household ?: return
        if (before.busy || before.error || key.database != before.selected ||
            (!key.shared && expected?.personal != null) ||
            (offline != null && (!offline.belongsTo(key) || expected?.personal != null)) ||
            (expected != null && expected.offline != offline) ||
            expected !== transferReview.value || (expected != null && expected.destination != key)) return
        mutable.value = before.copy(busy = true)
        viewModelScope.launch {
            try {
                val review = withContext(Dispatchers.IO) {
                    if (expected?.personal != null) {
                        KitchenTransfer.confirmPersonal(expected, store, rules)
                        null
                    } else {
                        if (offline != null) cloudCheck(store.canRestore(offline), "WRONG_HOUSEHOLD")
                        KitchenStore(getApplication<Application>(), offline).use { source ->
                            val transfer = KitchenTransfer(source, store, rules)
                            if (expected == null) transfer.review()
                            else {
                                transfer.confirm(expected)
                                null
                            }
                        }
                    }
                }
                joiningWithLocal = joining
                transferReview.value = review
                if (review == null) {
                    val after = withContext(Dispatchers.IO) { load(store, rules) }
                    val message = when {
                        after.pending == 0 && expected != null && expected.remaining > 0 ->
                            "Matching items were already in the household. Review the next batch in Settings."
                        after.pending == 0 -> "Matching items were already in the household."
                        expected != null && expected.remaining > 0 ->
                            "Batch copied. Sync, then review the next batch from the same source in Household."
                        offline != null -> "Items restored on this phone. Sync to send them to iCloud."
                        !key.shared -> "Items copied on this phone. Sync to save them in iCloud."
                        else -> "Kitchen copied on this phone. Sync to share the changes with your household."
                    }
                    mutable.value = after.copy(householdNotice = message)
                    refreshExpiry()
                } else mutable.value = before
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                transferReview.value = null
                val message = when ((e as? CloudFailure)?.code) {
                    "UNSENT_CHANGES" -> "Sync pending changes before bringing your kitchen along."
                    "WRONG_HOUSEHOLD" -> "This offline copy is no longer available for this kitchen."
                    "RECORD_TYPE_CHANGED", "RECORD_COLLISION" -> "These records have conflicting IDs. Your copy hasn’t changed."
                    "REVIEW_CHANGED" -> "Your kitchen changed. Review the copy again."
                    "PHOTO_UNAVAILABLE", "PHOTO_MISMATCH" -> "Check the photos in the original kitchen and try again."
                    "BATCH_TOO_LARGE" -> "An item is too large to sync. Review the original kitchen."
                    else -> "Couldn’t finish copying. Check the household before trying again."
                }
                mutable.value = withContext(Dispatchers.IO) {
                    runCatching { load(store, rules) }.getOrDefault(before.copy(error = true))
                }.copy(householdNotice = message)
            }
        }
    }

    internal val photos get() = store.photos
    internal val currentHousehold get() = store.household
    fun useLocal() = exchange(null)
    fun cancelSync() { connection?.cancel() }

    internal fun dismissHouseholdNotice() {
        mutable.value = mutable.value.copy(householdNotice = null)
    }

    // Clear the former member's visible state, widgets and cache before
    // waiting on any browser callback. A different account only hides it.
    private suspend fun returnToLocal(key: HouseholdKey, rules: Placement, remove: Boolean, message: String): KitchenState {
        check(store.household == key && (!remove || key.shared))
        mutable.value = KitchenState(busy = true)
        return withContext(Dispatchers.IO) {
            selection.select(null)
            val app = getApplication<Application>()
            // Drain readers of the former selection before removing SQLite,
            // and replace old notifications even if browser teardown stalls.
            effects.timers()
            effects.expiry()
            store.close()
            val removed = !remove || runCatching {
                synchronized(overviewReaders) {
                    app.deleteDatabase(key.database) || !app.getDatabasePath(key.database).exists()
                }
            }.getOrDefault(false)
            store = KitchenStore(app)
            val notice = if (removed) message else "$message The previous copy couldn’t be removed."
            runCatching { load(store, rules) }.getOrDefault(KitchenState(error = true))
                .copy(syncStatus = notice, householdNotice = notice)
        }
    }

    // Membership has already ended. Clear the former selection first, so
    // a lost browser connection or process death cannot reopen it. The
    // second handshake only authorizes a read of this member's private zone.
    private suspend fun afterMembershipEnded(
        member: HouseholdKey, rules: Placement, channel: HouseholdConnection, left: Boolean,
    ): KitchenState {
        val reason = if (left) "You left the household." else "Shared kitchen access ended."
        val local = returnToLocal(member, rules, true, "$reason Your local kitchen is open.")
        val app = getApplication<Application>()
        if (local.error || withContext(Dispatchers.IO) { app.getDatabasePath(member.database).exists() }) {
            withContext(Dispatchers.IO) { runCatching { channel.finish(left) } }
            return local
        }
        mutable.value = local.copy(busy = true, syncing = true, householdNotice = null, syncStatus = reason)
        return withContext(Dispatchers.IO) {
            // The departure is confirmed even if the member opted out of
            // opening their personal kitchen. A new read has its own result.
            var success = true
            try {
                val api = channel.openPersonalAfterExit()?.let(selection::bind) ?: return@withContext local
                success = false
                val personal = member.personalKey().copy(revision = api.key.revision)
                cloudCheck(api.key.account == personal.account, "ACCOUNT_CHANGED")
                cloudCheck(api.key == personal, "WRONG_HOUSEHOLD")
                val db = KitchenStore(app, personal)
                try {
                    val refreshed = CloudSync(db, rules).restorePersonal(api)
                    val state = load(db, rules)
                    val notice = if (refreshed) "$reason Your personal iCloud kitchen is open."
                        else "$reason Your personal kitchen is open with offline changes. Sync to check for updates."
                    selection.select(personal)
                    store.close()
                    store = db
                    success = true
                    state.copy(syncStatus = notice, householdNotice = notice)
                } catch (e: Exception) {
                    db.close()
                    throw e
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                success = false
                val detail = when ((e as? CloudFailure)?.code) {
                    "ACCOUNT_CHANGED", "WRONG_HOUSEHOLD" -> "The Apple Account or kitchen changed."
                    "ZONE_NOT_FOUND", "USER_DELETED_ZONE" -> "No personal iCloud kitchen was found."
                    else -> "Couldn’t reopen your personal iCloud kitchen. Reconnect from Household."
                }
                val notice = "$reason Your local kitchen is open. $detail"
                local.copy(syncStatus = notice, householdNotice = notice)
            } finally {
                runCatching { channel.finish(success) }
            }
        }
    }

    internal suspend fun offlineKitchens(owner: HouseholdKey? = null) = withContext(Dispatchers.IO) {
        selection.copies().filter { owner == null || selection.canRestore(it, owner) }
    }

    internal fun openOffline(copy: OfflineKitchen) {
        val before = mutable.value
        val rules = before.placement ?: return
        if (before.busy || before.error || store.source != null) return
        mutable.value = before.copy(busy = true)
        viewModelScope.launch {
            mutable.value = withContext(Dispatchers.IO) {
                runCatching {
                    require(copy in selection.copies())
                    selectOffline(copy, rules)
                }.getOrElse { before.copy(householdNotice = "Couldn’t open this saved kitchen.") }
            }
            undo.dismiss()
            refreshTimers()
        }
    }

    private fun selectOffline(copy: OfflineKitchen, rules: Placement): KitchenState {
        val db = KitchenStore(getApplication<Application>(), copy)
        return try {
            val next = load(db, rules)
            selection.select(copy)
            store.close()
            store = db
            next
        } catch (e: Exception) {
            db.close()
            throw e
        }
    }

    private fun keepOffline(owner: HouseholdKey, rules: Placement, confirmed: Boolean): KitchenState {
        val copy = selection.retain(owner)
        val message = if (confirmed)
            "Kitchen removed from iCloud. Your copy stays editable on this phone. Sync is off."
        else syncMessage(CloudFailure("REMOVAL_UNCONFIRMED"))
        return selectOffline(copy, rules).copy(syncStatus = message, householdNotice = message)
    }

    internal fun exchange(channel: HouseholdConnection?, leaving: HouseholdKey? = null, managing: HouseholdKey? = null,
                          previewing: HouseholdKey? = null) {
        val before = mutable.value
        val rules = before.placement
        if (before.busy || rules == null || store.source is ServerKey) {
            channel?.close()
            return
        }
        val removing = channel?.removing == true
        val creating = channel?.creating == true
        val owner = store.household
        val recovery = (store.source as? OfflineKitchen)?.takeIf { channel?.restoring == true }
        if ((channel?.restoring == true && (recovery == null || before.error || before.selected != recovery.database ||
                removing || leaving != null || managing != null || previewing != null)) ||
            (store.source is OfflineKitchen && channel != null && recovery == null) ||
            (removing && (creating || leaving != null || managing != null || previewing != null ||
                owner?.shared != false || owner.database != before.selected || before.error ||
                before.pending != 0 || before.awaitingReceipt))) {
            channel?.close()
            return
        }
        if (creating && recovery == null && (before.error || before.selected != "local" || store.source != null ||
                previewing != null || managing != null || leaving != null)) {
            channel?.close()
            return
        }
        if (previewing != null && (channel == null || !previewing.shared || managing != null || leaving != null ||
                before.error || store.household != previewing || before.selected != previewing.database ||
                before.pending != 0 || before.awaitingReceipt || transferReview.value != null)) {
            channel?.close()
            return
        }
        if (managing != null && (channel == null || leaving != null || managing.shared ||
                store.household != managing || before.selected != managing.database || before.error)) {
            channel?.close()
            return
        }
        if (leaving != null && (channel == null || !leaving.shared || store.household != leaving ||
                before.pending != 0 || before.awaitingReceipt || before.sharedRecipe != null || before.session?.keep == true)) {
            channel?.close()
            return
        }
        transferReview.value = null
        connection = channel
        undo.dismiss()
        mutable.value = before.copy(busy = true, syncing = channel != null, syncStatus = null, people = null,
            managingHousehold = managing != null)
        viewModelScope.launch {
            try {
                var offerCopy = false
                var personalReview: KitchenTransferReview? = null
                var reviewNotice: String? = null
                val result = if (removing) {
                    withContext(Dispatchers.IO) {
                        val key = requireNotNull(owner)
                        val api = selection.bind(requireNotNull(channel).open())
                        cloudCheck(api.key == key, "WRONG_HOUSEHOLD")
                        CloudSync(store, rules).removePersonal(api) { selection.retain(key) }
                        keepOffline(key, rules, confirmed = true)
                    }
                } else if (previewing != null) {
                    personalReview = withContext(Dispatchers.IO) {
                        val api = requireNotNull(channel).open()
                        KitchenTransfer.previewPersonal(api, store, rules)
                    }
                    before.copy(syncStatus = null)
                } else if (managing != null) {
                    withContext(Dispatchers.IO) {
                        val api = selection.bind(requireNotNull(channel).open())
                        cloudCheck(api.key == managing, "WRONG_HOUSEHOLD")
                        val message = when (api.manage()) {
                            "invite" -> "Invitation saved. Use Chrome to share the private link."
                            "resend" -> "The invitation is still waiting. Use Chrome to share the private link."
                            "stop" -> "Sharing stopped. Your kitchen stays on this phone and in iCloud."
                            "cancel" -> "Invitation cancelled."
                            "remove" -> "Member removed."
                            else -> throw CloudFailure("OWNER_UNCONFIRMED")
                        }
                        before.copy(people = api.people, syncStatus = message, householdNotice = message)
                    }
                } else if (leaving != null) {
                    withContext(Dispatchers.IO) {
                        val api = requireNotNull(channel).open()
                        cloudCheck(api.key == leaving, "WRONG_HOUSEHOLD")
                        CloudSync(store, rules).leave(api)
                    }
                    afterMembershipEnded(leaving, rules, requireNotNull(channel), left = true)
                } else withContext(Dispatchers.IO) {
                    val api = channel?.open()?.let(selection::bind)
                    val key = api?.key
                    val previous = store.household
                    if (recovery != null) {
                        cloudCheck(key != null && selection.canRestore(recovery, key), "ACCOUNT_CHANGED")
                    }
                    if (key != null && previous != null) {
                        cloudCheck(key.account == previous.account, "ACCOUNT_CHANGED")
                        cloudCheck(key == previous, "WRONG_HOUSEHOLD")
                    }
                    val history = if (store.source == key) store.deletions else DeletionHistory(key)
                    val app = getApplication<Application>()
                    val reviewLocal = if (key?.shared == true) channel?.reviewLocal else null
                    offerCopy = recovery != null || previous == null && key != null &&
                        (before.items.isNotEmpty() || before.recipes.isNotEmpty() ||
                            before.meals.isNotEmpty() || before.outcomes.isNotEmpty()) &&
                        (reviewLocal ?: (creating || !app.getDatabasePath(key.database).exists()))
                    val db = KitchenStore(app, key, history)
                    try {
                        if (creating) CloudSync(db, rules).createPersonal(requireNotNull(api))
                        else if (recovery != null) offerCopy = CloudSync(db, rules).restorePersonal(requireNotNull(api))
                        else if (api != null) try {
                            CloudSync(db, rules).sync(api)
                        } catch (issue: CloudFailure) {
                            if (issue !is CheckoutConflict && issue !is AmountConflict && issue !is RecipeConflict) throw issue
                            // Allow the verified account to reopen its own
                            // cache for review even when sync is paused.
                            offerCopy = false
                            reviewNotice = syncMessage(issue)
                        }
                        val state = load(db, rules)
                        selection.select(key)
                        store.close()
                        store = db
                        if (reviewNotice != null) state.copy(syncStatus = reviewNotice, householdNotice = reviewNotice)
                        else if (recovery != null && !offerCopy) {
                            val message = "Sync outstanding changes, then open Household to review your offline copy."
                            state.copy(syncStatus = message, householdNotice = message)
                        } else state.copy(people = api?.people, syncStatus = when (key?.environment) {
                            null -> "Local kitchen open."
                            "development" -> "Test kitchen synced."
                            else -> "iCloud household synced."
                        })
                    } catch (e: Exception) {
                        db.close()
                        throw e
                    }
                }
                if (leaving == null) withContext(Dispatchers.IO) {
                    // A completed download may have left a decision in SQLite.
                    // Report it only after the selected kitchen was reloaded.
                    val review = result.householdReview.takeIf { reviewNotice != null }
                    runCatching {
                        if (review != null) channel?.finishReview(review)
                        else channel?.finish(reviewNotice == null)
                    }
                }
                if (personalReview != null) {
                    joiningWithLocal = false
                    transferReview.value = personalReview
                }
                mutable.value = result
                if (offerCopy) transferKitchen(joining = true, offline = recovery)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val code = (e as? CloudFailure)?.code
                val key = store.household
                val revoked = previewing == null && e is SharedZoneRemoved &&
                    e.household == key && key?.shared == true
                val detached = key?.shared == false && previewing == null && managing == null &&
                    (e is PersonalZoneRemoved || removing && selection.detached(key))
                val result = if (detached) {
                    withContext(Dispatchers.IO) {
                        runCatching { keepOffline(requireNotNull(key), rules, confirmed = e is PersonalZoneRemoved) }
                            .getOrElse { before.copy(error = true, people = null,
                                householdNotice = "Couldn’t reopen the offline kitchen. Restart Sous Chef to try again.") }
                    }
                } else if (revoked) {
                    afterMembershipEnded(requireNotNull(key), rules, requireNotNull(channel), left = false)
                } else if (key != null && code == "ACCOUNT_CHANGED") {
                    returnToLocal(key, rules, false,
                        "Apple Account changed. Switched to local kitchen. Previous edits remain on this device.")
                } else {
                    // A fetch can succeed before a send fails. Refresh native rows and pending counts.
                    withContext(Dispatchers.IO) {
                        val message = when {
                            recovery != null && code in setOf("ACCOUNT_CHANGED", "WRONG_HOUSEHOLD") ->
                                "Use the same Apple Account that owned this offline kitchen."
                            recovery != null && code in setOf("ZONE_NOT_FOUND", "USER_DELETED_ZONE") ->
                                "No matching iCloud kitchen was found. Create one to restore your items."
                            recovery != null && code in setOf("KITCHEN_EXISTS", "PREVIOUS_KITCHEN") ->
                                "Choose Open existing kitchen to review your saved items."
                            recovery != null && code == "CANCELLED" -> "Restore cancelled."
                            creating && code !in setOf("PREVIOUS_KITCHEN", "KITCHEN_EXISTS", "SITE_UNAVAILABLE",
                                "BROWSER_UNAVAILABLE", "TEST_MARKER_REQUIRED", "USER_DELETED_ZONE") ->
                                syncMessage(CloudFailure("SETUP_UNCONFIRMED"))
                            previewing != null && code == "CANCELLED" -> "Personal kitchen preview cancelled."
                            managing != null && code == "CANCELLED" -> "Household review cancelled."
                            else -> syncMessage(e)
                        }
                        if (previewing != null) before.copy(syncStatus = message)
                        else runCatching { load(store, rules) }.getOrDefault(before).copy(people = null, syncStatus = message)
                    }
                }
                if (!revoked) withContext(Dispatchers.IO) {
                    runCatching { channel?.finish(detached && e is PersonalZoneRemoved) }
                }
                val retry = channel?.unsentInvitation?.retryAfter(code)
                if (retry != null && before.selected == "local" && result.selected == "local" &&
                    !result.error && invitation.value == null) {
                    invitation.value = retry
                    mutable.value = result.copy(syncStatus = null)
                } else mutable.value = result
            } finally {
                channel?.close()
                connection = null
                refreshTimers()
            }
        }
    }

    override fun onCleared() {
        preparedExport?.close()
        discardBackup()
        connection?.cancel()
        if (manageJobs) ServerJobs.detach(this) { store.close() } else store.close()
    }
}
