package com.georgevina.souschef

// Keep category, storage and packaging vocabulary aligned with the iOS
// ProductParser. Both platforms run against tests/fixtures/open-food-facts.
internal object ProductRules {
    val measurePattern = Regex("""(\d+(?:[.,]\d+)?)\s*(fl\.?\s*oz|fluid\s*ounces?|ounces?|oz|lbs?|pounds?|kilograms?|kilos?|kg|grammes?|grams?|gr|g|millilit(?:er|re)s?|ml|cl|dl|lit(?:er|re)s?|l|gallons?|gal|quarts?|qt|pints?|pt)\.?(?![a-z])""", RegexOption.IGNORE_CASE)
    val components = Regex("""\b(caps?|lids?|labels?|films?|seals?|wrappers?|sleeves?|straws?)\b""", RegexOption.IGNORE_CASE)
    val freezerText = Regex("""\b(keep|store|stored|kept)\s+frozen\b|-\s?18\s?°|\bsurgel|\bcongel""", RegexOption.IGNORE_CASE)
    val fridgeText = Regex("""\b(keep|store|stored|kept)\s+(refrigerated|chilled|cold|in\s+(a|the|your)\s+(fridge|refrigerator))\b|\brefrigerate\b|\bbetween\s+[0-4]\s?°?\s?c?\s+and\s+[4-8]\s?°|\b[0-4]\s?°?c?\s?(-|to|and)\s?[4-8]\s?°\s?c|\bconserver au r[ée]frig|\bau frais entre""", RegexOption.IGNORE_CASE)
    val notFridgeText = Regex("""\b(do not|don't|no need to|ne pas)\s+(refrigerat|mettre au r[ée]frig)""", RegexOption.IGNORE_CASE)
    val pantryText = Regex("""\b(cool,?\s*(and\s+)?dry|dry\s+place|room temperature|ambient|endroit (frais et )?sec|à l'abri de la chaleur)\b""", RegexOption.IGNORE_CASE)
    val fridgeTags = Regex("""\b(yogh?urts?|cheeses?|milks?|butters?|creams?|kefirs?|eggs|meats?|poultr\w*|fish(es)?|seafoods?|sausages?|hams?|tofus?|hummus|refrigerated|chilled|fresh (meats?|pastas?|cheeses?|creams?|juices?|doughs?))\b""", RegexOption.IGNORE_CASE)
    val shelfTags = Regex("""\b(canned|tinned|dried|dry|uht|long life|shelf stable|powder\w*|instant|condensed|evaporated|peanut butters?|nut butters?|jerky)\b""", RegexOption.IGNORE_CASE)
    val umbrellaTags = Regex("""^(plant based foods( and beverages)?|beverages and beverages preparations|foods|groceries|breakfasts|meals|sweet snacks|salty snacks)$""", RegexOption.IGNORE_CASE)

    val containers = listOf(
        Regex("""\b(cans?|tins?)\b""") to "can",
        Regex("""\bjars?\b""") to "jar",
        Regex("""\bbottles?\b""") to "bottle",
        Regex("""\b(box(es)?|cartons?|bricks?)\b""") to "box",
        Regex("""\b(bags?|sachets?|pouch(es)?)\b""") to "bag",
        Regex("""\b(packs?|packets?|packages?|pkgs?|tubs?|pots?|trays?|containers?)\b""") to "pkg",
    )

    val categoryRules = listOf(
        Regex("""\b(canned|tinned)\b""") to "Canned Goods",
        Regex("""\b(spreads?|peanut butters?|nut butters?|honeys?|jams?|marmalades?|syrups?|oils?|flours?|sugars?|baking|cocoa powders?)\b""") to "Pantry",
        Regex("""\b(dairies|dairy|milks?|cheeses?|yogh?urts?|butters?|creams?|kefirs?|eggs)\b""") to "Dairy",
        Regex("""\b(meats?|poultr\w*|chickens?|beef|pork|hams?|sausages?|bacon|fish(es)?|seafoods?|shrimps?|prawns?|salmons?|tunas?|turkeys?)\b""") to "Meat & Seafood",
        Regex("""\b(breads?|bakery|baked goods|pastr\w*|buns?|bagels?|tortillas?|croissants?|muffins?)\b""") to "Bakery",
        Regex("""\b(beverages?|drinks?|waters?|juices?|sodas?|colas?|coffees?|teas?|lemonades?|smoothies?)\b""") to "Beverages",
        Regex("""\b(pastas?|noodles?|spaghetti|macaroni|penne|fusilli|lasagn\w*|ramen)\b""") to "Pasta & Noodles",
        Regex("""\b(rices?|grains?|cereals?|oats?|oatmeals?|quinoa|couscous|mueslis?|granolas?)\b""") to "Grains & Rice",
        Regex("""\b(spices?|seasonings?|herbs?|salts?)\b""") to "Spices & Seasonings",
        Regex("""\b(condiments?|sauces?|ketchups?|mustards?|mayonnaises?|dressings?|vinegars?|salsas?|pickles?)\b""") to "Condiments & Sauces",
        Regex("""\b(snacks?|chips|crisps|crackers?|cand(y|ies)|chocolates?|biscuits?|cookies?|bars|confectioner\w*|popcorn|nuts)\b""") to "Snacks",
        Regex("""\b(fruits?|vegetables?|produce|salads?|legumes?|beans?|potatoes?)\b""") to "Produce",
    )

    val badges = listOf(
        listOf("en:organic", "en:eu-organic", "en:usda-organic", "en:bio") to "Organic",
        listOf("en:gluten-free", "en:no-gluten") to "Gluten-free",
        listOf("en:kosher") to "Kosher",
        listOf("en:halal") to "Halal",
        listOf("en:fair-trade", "en:fairtrade-international", "en:fair-trade-usa") to "Fair trade",
        listOf("en:no-added-sugar") to "No added sugar",
        listOf("en:no-gmos", "en:non-gmo-project", "en:non-gmo-project-verified") to "Non-GMO",
    )
}
