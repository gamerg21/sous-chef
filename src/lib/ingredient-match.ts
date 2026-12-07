/**
 * Whether a pantry item is the food a recipe ingredient names when the two
 * names aren't the same: "Pasture Raised Brown Eggs, 12 ct" is the recipe's
 * "large eggs", but "Egg noodles" isn't "eggs" and "Garlic salt" isn't "salt".
 *
 * The words are in `ingredient-words.json`. iOS reads an identical copy,
 * `ios/SousChef/Domain/IngredientWords.json`, with the same matching
 * (`IngredientMatch`); a test keeps the two files the same, and both
 * platforms run the cases in `tests/fixtures/ingredient-match-cases.json`.
 */
import lists from "./ingredient-words.json";
import { foodStem, foodWords } from "./storage-placement";

/**
 * The words that name a food, as stems; the words in it that can clash
 * ("salted", "nonfat"); and what it's packed in or served with ("water" in
 * "Tuna in water"), after `joiner`.
 */
export interface Food { words: string[]; flags: string[]; tail: string[]; joiner: string; purpose: string[]; noted?: string[] }

/** Words to find in a name and what they become; nothing, for words that are dropped. */
type Phrase = { parts: string[]; replacement: string[] };

const stems = (text: string) => foodWords(text).map(foodStem);
const sorted = (phrases: Phrase[]) => phrases.filter((phrase) => phrase.parts.length).sort((a, b) => b.parts.length - a.parts.length);
const dropped = (texts: string[]) => sorted(texts.map((text) => ({ parts: stems(text), replacement: [] })));
const becoming = (groups: Record<string, string[]>) =>
  sorted(Object.entries(groups).flatMap(([food, names]) => names.map((name) => ({ parts: stems(name), replacement: stems(food) }))));

// "Tuna in water", "yogurt with granola": the food comes before these.
const PREPOSITIONS = new Set(["with", "in", "for", "from"]);
const DESCRIPTORS = dropped(lists.descriptors);
// "Bone-in" is a description, not where the food is packed.
const BEFORE_CUT = DESCRIPTORS.filter((phrase) => phrase.parts.some((part) => PREPOSITIONS.has(part)));
const PACKAGING = dropped(lists.packaging);
const MEASURES = new Set(lists.measures.flatMap(stems));
const PREP = dropped(lists.prep);
const SAME_AS = becoming(lists.sameAs);
const PART_OF = becoming(lists.partOf);
const KINDS = new Map(Object.entries(lists.kinds as Record<string, string[]>).map(([food, words]) => [stems(food).at(-1) ?? food, dropped(words)]));
const CONFLICTS = lists.conflicts.map((group) => new Set(group.map((text) => stems(text).join(" "))));
// Said in the recipe, the pantry item has to say it too ("lactose free").
const REQUIRED = new Set(lists.required.map((text) => stems(text).join(" ")));
// Required only when the name says it: in a note, "cooked and crumbled" is a step, not pre-cooked food.
const REQUIRED_IN_NAME = new Set(lists.requiredInName.map((text) => stems(text).join(" ")));
// Said in the recipe ("2 eggs, separated"), the pantry item has to be one that can be split.
const NEEDS_SEPARABLE = new Set(lists.needsSeparable.map((text) => stems(text).join(" ")));
// Said in the recipe, the pantry item mustn't say these unless it says the recipe's word too:
// "fresh tomatoes" aren't "Diced Tomatoes", but "Fresh Diced Tomatoes" are fine.
const ONE_WAY = new Map(Object.entries(lists.oneWay as Record<string, string[]>).map(([word, others]) => [stems(word).join(" "), new Set(others.map((other) => stems(other).join(" ")))]));
const CONFLICT_PHRASES = sorted([...CONFLICTS.flatMap((group) => [...group]), ...REQUIRED, ...REQUIRED_IN_NAME, ...NEEDS_SEPARABLE,
  ...[...ONE_WAY].flatMap(([word, others]) => [word, ...others])].map((text) => ({ parts: text.split(" "), replacement: [] })));
// Words that rule a pantry item out for one food, wherever they are: "Eggs in brine" aren't eggs to bake with.
const NOT_FOR = new Map(Object.entries(lists.notFor as Record<string, string[]>).map(([food, words]) => [stems(food).at(-1) ?? food, new Set(words.flatMap(stems))]));
const DISHES = new Set(lists.dishes.flatMap(stems));
const DIFFERENT_FOODS = new Set(lists.differentFoods.flatMap(stems));
// A carton of liquid egg can't be split into yolks and whites.
const NOT_SEPARABLE = new Set(lists.notSeparable.flatMap(stems));
// "Eggs in brine, hard-boiled" aren't eggs to bake with.
const PROCESSED = new Set(lists.processed.flatMap(stems));

/** The phrase starting at `index`, the longest first. */
const phraseAt = (phrases: Phrase[], words: string[], index: number) =>
  phrases.find(({ parts }) => parts.every((part, offset) => words[index + offset] === part));

/** Each phrase where it starts; other words stay as they are. */
function replace(phrases: Phrase[], words: string[]): string[] {
  const result: string[] = [];
  for (let index = 0; index < words.length;) {
    const phrase = phraseAt(phrases, words, index);
    if (phrase) {
      result.push(...phrase.replacement);
      index += phrase.parts.length;
    } else {
      result.push(words[index]);
      index += 1;
    }
  }
  return result;
}

/** The phrases found in the words, as text. */
function found(phrases: Phrase[], words: string[]): string[] {
  const result: string[] = [];
  for (let index = 0; index < words.length;) {
    const phrase = phraseAt(phrases, words, index);
    if (phrase) result.push(phrase.parts.join(" "));
    index += phrase?.parts.length ?? 1;
  }
  return result;
}

const isNumber = (word: string) => /^\d+[a-z]*$/.test(word);

/**
 * A package's amount: "12 ct", "5 lb", "16oz", "2 x 12 fl oz", "1/2 gallon",
 * "half gallon", a number at the end. A number stays when it isn't an amount ("Tipo 00 flour"), and so
 * does a "%" ("2% milk").
 */
function withoutAmounts(words: string[]): string[] {
  const result: string[] = [];
  let afterNumber = false;
  words.forEach((word, index) => {
    const next = words[index + 1];
    const amount = next === undefined || isNumber(next) || MEASURES.has(next) || phraseAt(PACKAGING, words, index + 1) !== undefined;
    if (isNumber(word) && (/[a-z]/.test(word) || amount)) afterNumber = true;
    else if (afterNumber && MEASURES.has(word)) return;
    else if (MEASURES.has(word) && next !== undefined && MEASURES.has(next)) afterNumber = true;
    else { afterNumber = false; result.push(word); }
  });
  return replace(PACKAGING, result);
}

function food(name: string, side: "pantry" | "recipe" | "part"): Food {
  let words = replace(SAME_AS, stems(name));
  // Clashing words count wherever they are ("Bone-in", "Milk 2%").
  const flags = found(CONFLICT_PHRASES, words);
  words = replace(BEFORE_CUT, words);
  let tail: string[] = [];
  let joiner = "";
  const cut = words.findIndex((word, index) => index > 0 && PREPOSITIONS.has(word));
  if (cut > 0) [words, joiner, tail] = [words.slice(0, cut), words[cut], words.slice(cut + 1)];
  // "Butter for greasing", "Beef for stew" say what it's for, not what it is.
  let purpose: string[] = [];
  if (joiner === "for") [joiner, tail, purpose] = ["", [], side === "pantry" ? withoutAmounts(tail) : tail];
  if (side === "pantry") tail = withoutAmounts(tail);
  // "Chicken with rice soup" is soup, and so is "… in mushroom sauce, ready to serve".
  if (tail.some((word) => DISHES.has(word))) return { words: [], flags, tail, joiner, purpose };
  if (side === "pantry") words = withoutAmounts(words);
  else words = replace(PREP, words);
  if (side === "recipe") words = replace(PART_OF, words);
  words = replace(DESCRIPTORS, words);
  // Words that only describe one food go in front of it, wherever it is ("Brown Egg Whites").
  const head = words.findLastIndex((word) => KINDS.has(word));
  if (head >= 0) words = [...replace(KINDS.get(words[head])!, words.slice(0, head)), ...words.slice(head)];
  return { words, flags, tail, joiner, purpose };
}

// The list never changes, so each name's food is worked out once.
const pantryFoods = new Map<string, Food>();
const recipeFoodLists = new Map<string, Food[]>();
function remember<T>(cache: Map<string, T>, key: string, make: () => T): T {
  const known = cache.get(key);
  if (known) return known;
  if (cache.size > 5000) cache.clear();
  const value = make();
  cache.set(key, value);
  return value;
}

/** A pantry name's food: without amounts, packaging and descriptions. */
export const pantryFood = (name: string): Food => remember(pantryFoods, name, () => food(name, "pantry"));

/**
 * A recipe ingredient's food, most specific first: as written ("egg whites")
 * and, for part of a food, the whole food ("egg"). Preparation is left out.
 */
export function recipeFoods(name: string, note = ""): Food[] {
  return remember(recipeFoodLists, `${name}\u0000${note}`, () => {
    // A note like "cubed" or "separated" asks for the same things the name would.
    const extra = note ? found(CONFLICT_PHRASES, affirmed(replace(SAME_AS, stems(note)))) : [];
    const [part, whole] = [food(name, "part"), food(name, "recipe")].map((one) => ({ ...one, noted: extra }));
    // A part ends the name: "egg yolks", not "egg yolk ravioli".
    return part.words.at(-1) === whole.words.at(-1) ? [part] : [part, whole];
  });
}

/**
 * The pantry food has every word of the recipe's, ends in the same food word,
 * its extra words don't make it another food, it's packed in what the recipe
 * says and isn't mixed with something else, and neither says something the other contradicts ("salted" for "unsalted").
 */
export function covers(stock: Food, recipe: Food): boolean {
  const last = recipe.words.at(-1);
  if (!last || stock.words.at(-1) !== last || !recipe.words.every((word) => stock.words.includes(word))) return false;
  if (stock.words.some((word) => !recipe.words.includes(word) && DIFFERENT_FOODS.has(word))) return false;
  if (recipe.tail.length && recipe.tail.join(" ") !== stock.tail.join(" ")) return false;
  // "Diced tomatoes with green chilies" isn't plain diced tomatoes; "Peaches in syrup" are peaches.
  if (!recipe.tail.length && stock.joiner === "with") return false;
  // Both say what they're for, so a brand like "Food for Life" isn't all that's compared.
  if (recipe.purpose.length && stock.purpose.length && recipe.purpose.join(" ") !== stock.purpose.join(" ")) return false;
  if (stock.tail.some((word) => PROCESSED.has(word) && !recipe.tail.includes(word))) return false;
  if (ruledOut(stock, recipe)) return false;
  return flagsAllow(stock, recipe.flags, recipe.noted ?? [], recipe.words);
}

/**
 * What the recipe asks for in so many words, by name (`named`) or in its note
 * (`noted`), against what the pantry item's name says.
 */
function flagsAllow(stock: Food, named: string[], noted: string[], food: string[]): boolean {
  const asked = [...named, ...noted];
  if (asked.some((flag) => NEEDS_SEPARABLE.has(flag)) && [...stock.words, ...stock.tail].some((word) => NOT_SEPARABLE.has(word))) return false;
  if (asked.some((flag) => REQUIRED.has(flag) && !stock.flags.includes(flag))) return false;
  if (named.some((flag) => REQUIRED_IN_NAME.has(flag) && !stock.flags.includes(flag))) return false;
  // ("Lemon juice" is still the "fresh lemon juice": juice is the food itself.)
  if (asked.some((flag) => !stock.flags.includes(flag) && [...(ONE_WAY.get(flag) ?? [])].some((other) => stock.flags.includes(other) && !food.includes(other)))) return false;
  return !CONFLICTS.some((group) => {
    const theirs = stock.flags.filter((flag) => group.has(flag)), ours = asked.filter((flag) => group.has(flag));
    // A pair of opposites: the pantry says the one the recipe doesn't ("Fresh Cooked Shrimp" for "fresh shrimp").
    if (group.size === 2) return ours.length > 0 && theirs.some((flag) => !ours.includes(flag));
    // A wider group: each says something the other doesn't: "1%" and "2%", even when both are "partly skimmed".
    return ours.some((flag) => !theirs.includes(flag)) && theirs.some((flag) => !ours.includes(flag));
  });
}

/**
 * What a note asks for: the words before it rules anything out ("raw, not
 * cooked" doesn't ask for cooked), leaving out alternatives ("fresh or frozen").
 */
function affirmed(words: string[]): string[] {
  const negation = words.findIndex((word) => ["not", "no", "without"].includes(word));
  const asked = negation < 0 ? words : words.slice(0, negation);
  return asked.filter((word, index) => word !== "or" && asked[index - 1] !== "or" && asked[index + 1] !== "or");
}

/**
 * Whether an exact pantry name still fits what the recipe's note asks for:
 * "Shrimp" isn't the "shrimp" of "1 lb shrimp, lactose-free" (nor "Raw Shrimp" of "cooked").
 */
export function noteAllows(stockName: string, ingredientName: string, note: string): boolean {
  if (!note) return true;
  const [noted] = recipeFoods(ingredientName, note);
  // Only what the note adds: the name already matched exactly.
  return !noted.noted?.length || flagsAllow(pantryFood(stockName), noted.flags, noted.noted, noted.words);
}

/** A word that rules the pantry item out for any food the recipe names: "Chunk chicken" for "chicken breast". */
function ruledOut(stock: Food, recipe: Food): boolean {
  const everything = [...stock.words, ...stock.tail];
  return recipe.words.some((word) => {
    const notFor = NOT_FOR.get(word);
    // Unless the recipe names it too: "Canned chicken" is the recipe's "canned chicken".
    // The name, not the note: "not packed in water" mustn't excuse "Chicken Breast in Water".
    const named = [...recipe.words, ...recipe.flags];
    return notFor !== undefined && everything.some((other) => notFor.has(other) && !named.includes(other));
  });
}

/** What the planner would use: the food as written, or the whole food a part can be split from. */
export function stockCovers(stockName: string, ingredientName: string, note = ""): boolean {
  return covers(pantryFood(stockName), recipeFoods(ingredientName, note)[0]) || isWholeFood(stockName, ingredientName, note);
}

/**
 * The pantry items that are the ingredient's food: `asWritten` ("Liquid egg
 * whites" for "egg whites"), and `wholeFood` for part of a food ("Eggs" for
 * "egg whites"), which only makes sense when the recipe counts them.
 */
export function looseStock<T extends { name: string }>(ingredientName: string, items: T[], note = ""): { asWritten: T[]; wholeFood: T[] } {
  const [first] = recipeFoods(ingredientName, note);
  const asWritten = items.filter((item) => covers(pantryFood(item.name), first));
  const wholeFood = items.filter((item) => !asWritten.includes(item) && isWholeFood(item.name, ingredientName, note));
  return { asWritten, wholeFood };
}

/** Whether a pantry item is the whole food a part comes from, and can be split: "Eggs" for "egg whites", not "Liquid whole eggs". */
export function isWholeFood(stockName: string, ingredientName: string, note = ""): boolean {
  const whole = recipeFoods(ingredientName, note)[1];
  const stock = pantryFood(stockName);
  return whole !== undefined && covers(stock, whole) && ![...stock.words, ...stock.tail].some((word) => NOT_SEPARABLE.has(word));
}

/** The part of a food a recipe asks for, such as "yolk" in "egg yolks"; nothing for a whole food. */
export function partOf(ingredientName: string): string | undefined {
  const [part, whole] = recipeFoods(ingredientName);
  return whole ? part.words.at(-1) : undefined;
}

/**
 * Whether a pantry item a part's line is linked to is the whole food, ignoring
 * what else the line asks for: "kosher egg yolks" linked to "Eggs" cracks eggs.
 */
export function isLinkedWholeFood(stockName: string, ingredientName: string): boolean {
  const whole = recipeFoods(ingredientName)[1];
  const stock = pantryFood(stockName);
  return whole !== undefined && stock.words.at(-1) === whole.words.at(-1)
    && !stock.words.some((word) => !whole.words.includes(word) && DIFFERENT_FOODS.has(word))
    && !ruledOut(stock, whole)
    && ![...stock.words, ...stock.tail].some((word) => NOT_SEPARABLE.has(word));
}
