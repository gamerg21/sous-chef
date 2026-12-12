package com.georgevina.souschef

// Keep the vocabulary and precedence of iOS Domain/AisleGuess.swift.
// Use the storage placement tokenizer so accents, plurals and & agree.
internal object Aisles {
    private data class Term(val parts: List<String>, val category: String?, val herb: Boolean)
    private val byLastWord = buildList<Term> {
        fun add(category: String?, names: String, herb: Boolean = false) {
            for (name in names.split(", ")) add(Term(words(name).map(::stem), category, herb))
        }
        add("Produce", "apple, banana, orange, clementine, mandarin, lemon, lime, grapefruit, grape, berry, strawberry, blueberry, raspberry, blackberry, cranberry, cherry, peach, pear, plum, nectarine, apricot, mango, pineapple, melon, watermelon, kiwi, avocado, fruit, tomato, potato, carrot, celery, cucumber, lettuce, romaine, spinach, kale, arugula, rocket, cabbage, bok choy, broccoli, cauliflower, zucchini, courgette, eggplant, aubergine, squash, pumpkin, mushroom, corn, sweetcorn, asparagus, green bean, snap pea, snow pea, beet, beetroot, radish, turnip, parsnip, fennel, leek, shallot, scallion, sprout, salad, vegetable")
        add("Produce", "garlic, garlic clove, ginger, onion, chili, chilli, chile, pepper, jalapeno, serrano, habanero, herb, basil, cilantro, coriander, parsley, mint, dill, chive, lemongrass", herb = true)
        add("Dairy", "milk, buttermilk, cream, creamer, half and half, creme fraiche, butter, margarine, cheese, cheddar, mozzarella, parmesan, feta, ricotta, mascarpone, halloumi, paneer, brie, yogurt, yoghurt, kefir, egg")
        add("Meat & Seafood", "chicken, beef, pork, lamb, turkey, duck, veal, bacon, sausage, ham, steak, mince, meat, meatball, burger, hamburger, hot dog, salami, pepperoni, chorizo, prosciutto, fish, fish cake, salmon, tuna, cod, tilapia, trout, shrimp, prawn, crab, lobster, scallop, mussel, clam, seafood")
        add("Frozen", "ice cream, ice, gelato, sorbet, popsicle, pea, fries, pizza, nugget, fish finger, fish stick, waffle, dumpling, edamame, hash brown, egg roll, spring roll")
        add("Bakery", "bread, loaf, baguette, sourdough, ciabatta, focaccia, brioche, bun, roll, bagel, tortilla, wrap, pita, pitta, naan, flatbread, croissant, muffin, crumpet, scone, pastry, cake, cupcake, pie, donut, doughnut, dough")
        add("Beverages", "juice, soda, cola, coke, lemonade, coffee, coffee bean, espresso, tea, hot chocolate, water, seltzer, wine, beer, ale, cider, kombucha, smoothie, drink")
        add("Canned Goods", "bean, chickpea, chick pea, black eyed pea, soup, broth, stock, bouillon, puree, passata, crushed tomato, diced tomato, coconut milk, coconut cream, condensed milk, evaporated milk, sardine, anchovy")
        add("Grains & Rice", "rice, oat, oatmeal, porridge, quinoa, couscous, bulgur, barley, farro, polenta, cornmeal, grits, grain, cereal, granola, muesli, cornflake, corn flake, bran flake, lentil, split pea")
        add("Pasta & Noodles", "pasta, noodle, spaghetti, macaroni, macaroni and cheese, mac and cheese, penne, fusilli, rigatoni, linguine, fettuccine, tagliatelle, lasagna, lasagne, orzo, gnocchi, ravioli, tortellini, vermicelli, ramen, udon, soba")
        add("Spices & Seasonings", "salt, salt and pepper, black pepper, white pepper, cayenne pepper, lemon pepper, crushed red pepper, peppercorn, spice, seasoning, rub, powder, flake, cumin, paprika, cinnamon, nutmeg, cayenne, clove, cardamom, allspice, saffron, anise, curry, masala, cumin seed, mustard seed, fennel seed, coriander seed, caraway seed, celery seed")
        add("Spices & Seasonings", "oregano, thyme, rosemary, sage, tarragon, turmeric, bay leaf, bay leaves", herb = true)
        add("Condiments & Sauces", "sauce, ketchup, mustard, mayo, mayonnaise, aioli, vinegar, dressing, vinaigrette, marinade, gravy, salsa, pesto, paste, relish, chutney, pickle, olive, caper, sriracha, tabasco, miso, horseradish, tahini")
        add("Snacks", "chip, crisp, cracker, cookie, biscuit, pretzel, popcorn, chocolate, candy, snack, bar, rice cake, jerky, nut, peanut, almond, walnut, pecan, cashew, pistachio, hazelnut")
        add("Pantry", "flour, sugar, sweetener, honey, syrup, molasses, jam, jelly, marmalade, spread, peanut butter, almond butter, cashew butter, nut butter, oil, shortening, lard, ghee, baking soda, bicarbonate of soda, baking powder, cocoa powder, milk powder, cream of tartar, yeast, cornstarch, cornflour, starch, cocoa, vanilla, vanilla bean, extract, gelatin, chocolate chip, breadcrumb, bread crumb, panko, cake mix, pancake mix, coconut, raisin, seed, sesame, chia")
        add(null, "food, soap, shampoo, detergent, towel, toilet roll, kitchen roll, plastic wrap, cling wrap, washing powder, baby powder, protein powder")
    }.groupBy { it.parts.last() }

    private fun best(input: List<String>, limit: Int): Term? {
        for (end in limit downTo 1) {
            val found = byLastWord[input[end - 1]].orEmpty().filter { term ->
                val start = end - term.parts.size
                start >= 0 && term.parts.indices.all { term.parts[it] == input[start + it] }
            }.maxByOrNull { it.parts.size }
            if (found != null) return found
        }
        return null
    }

    fun guess(name: String): String? {
        val parts = words(name)
        if (parts == listOf("pepper")) return "Spices & Seasonings"
        val input = parts.map(::stem)
        if ("frozen" in input) return "Frozen"
        if (input.any { it == "canned" || it == "tinned" } ||
            input.zipWithNext().any { (a, b) -> (a == "can" || a == "tin") && b == "of" }) return "Canned Goods"
        if ("pickled" in input) return "Condiments & Sauces"
        val cut = parts.indexOfFirst { it in listOf("with", "in", "for", "from") }
        val term = best(input, cut) ?: best(input, input.size) ?: return null
        val dry = input.any { it == "dried" || it == "ground" || it == "powdered" }
        if (term.herb && dry) return "Spices & Seasonings"
        if (term.herb && "fresh" in input) return "Produce"
        return if (dry && term.category == "Produce") "Pantry" else term.category
    }
}
