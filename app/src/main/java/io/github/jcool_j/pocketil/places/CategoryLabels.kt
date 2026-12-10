package io.github.jcool_j.pocketil.places

/** Hebrew display names for stored (English snake_case) place categories.
 *  Stored values stay untouched; this layer is display only. Unknown values
 *  never show English: they fall back to a Hebrew generic label or null. */
object CategoryLabels {
    private val labels = mapOf(
        "restaurant" to "מסעדה", "casual_eatery" to "מסעדה", "fast_food_restaurant" to "מזון מהיר",
        "cafe" to "בית קפה", "coffee_shop" to "בית קפה", "bakery" to "מאפייה", "bar" to "בר", "pub" to "פאב",
        "ice_cream_shop" to "גלידריה", "dessert_shop" to "קינוחים", "pizza_restaurant" to "פיצרייה",
        "gas_station" to "תחנת דלק", "fuel" to "תחנת דלק", "gas" to "תחנת דלק", "fueling_station" to "תחנת דלק",
        "hotel" to "בית מלון", "hostel" to "אכסניה", "bed_and_breakfast" to "צימר", "accommodation" to "לינה",
        "supermarket" to "סופרמרקט", "grocery" to "מכולת", "grocery_store" to "מכולת", "greengrocer" to "ירקן",
        "convenience_store" to "מיני מרקט", "butcher_shop" to "אטליז", "pharmacy" to "בית מרקחת",
        "pharmacy_and_drug_store" to "בית מרקחת", "drugstore" to "בית מרקחת",
        "bank" to "בנק", "bank_or_credit_union" to "בנק", "atm" to "כספומט",
        "parking" to "חניה", "parking_entrance" to "כניסה לחניה", "shopping_mall" to "קניון", "mall" to "קניון",
        "beach" to "חוף", "hospital" to "בית חולים", "clinic" to "מרפאה", "doctor" to "רופא",
        "dentist" to "רופא שיניים", "health_and_medical" to "בריאות ורפואה", "veterinarian" to "וטרינר",
        "school" to "בית ספר", "elementary_school" to "בית ספר יסודי", "college_university" to "מוסד להשכלה גבוהה",
        "kindergarten" to "גן ילדים", "education" to "חינוך", "library" to "ספרייה", "museum" to "מוזיאון",
        "synagogue" to "בית כנסת", "place_of_worship" to "בית תפילה", "religious_organization" to "מוסד דתי",
        "post_office" to "דואר", "police_station" to "תחנת משטרה", "fire_station" to "תחנת כיבוי",
        "government_office" to "משרד ממשלתי", "city_hall" to "עירייה", "community_services_non_profits" to "עמותה",
        "park" to "פארק", "playground" to "גן שעשועים", "gym" to "חדר כושר", "fitness_center" to "חדר כושר",
        "sports_club" to "מועדון ספורט", "swimming_pool" to "בריכה", "stadium" to "אצטדיון",
        "cinema" to "קולנוע", "movie_theater" to "קולנוע", "theatre" to "תיאטרון", "night_club" to "מועדון לילה",
        "hair_salon" to "מספרה", "beauty_salon" to "מכון יופי", "barber" to "ספר", "spa" to "ספא",
        "clothing_store" to "חנות בגדים", "shoe_store" to "חנות נעליים", "jewelry_store" to "צורפות",
        "electronics" to "חנות אלקטרוניקה", "electronics_store" to "חנות אלקטרוניקה", "book_store" to "חנות ספרים",
        "florist" to "חנות פרחים", "furniture_store" to "חנות רהיטים", "hardware_store" to "חנות כלי עבודה",
        "department_store" to "חנות כלבו", "shopping" to "קניות", "professional_services" to "שירותים מקצועיים",
        "lawyer" to "עורך דין", "accountant" to "רואה חשבון", "real_estate" to "נדל\"ן", "insurance_agency" to "סוכנות ביטוח",
        "car_dealer" to "סוכנות רכב", "car_repair" to "מוסך", "automotive_repair" to "מוסך", "car_wash" to "שטיפת רכב",
        "automotive" to "רכב", "ev_charging_station" to "עמדת טעינה", "bus_station" to "תחנת אוטובוס",
        "train_station" to "תחנת רכבת", "airport" to "שדה תעופה", "taxi_service" to "מונית",
        "laundry" to "מכבסה", "dry_cleaning" to "ניקוי יבש", "pet_store" to "חנות חיות", "toilets" to "שירותים",
        "attractions_and_activities" to "אטרקציה", "arts_and_entertainment" to "בידור ואמנות",
        "active_life" to "ספורט ופנאי", "beauty_and_spa" to "יופי וספא", "food" to "אוכל",
        "eat_and_drink" to "אוכל ושתייה", "event_venue" to "אולם אירועים", "wedding_venue" to "אולם אירועים",
    )

    /** Hebrew label for a stored category, or null when none can be derived. */
    fun label(stored: String?): String? {
        val key = stored?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        labels[key]?.let { return it }
        // Compound ids such as "thai_restaurant": use the Hebrew for their head word.
        val head = key.substringAfterLast('_')
        return when (head) {
            "restaurant" -> "מסעדה"; "cafe" -> "בית קפה"; "bar" -> "בר"; "store", "shop" -> "חנות"
            "school" -> "בית ספר"; "clinic" -> "מרפאה"; "station" -> "תחנה"; "hotel" -> "בית מלון"
            "church", "mosque", "synagogue" -> "בית תפילה"; "gym" -> "חדר כושר"; "bakery" -> "מאפייה"
            "salon" -> "מכון יופי"; "services", "service" -> "שירותים"
            else -> if (key.all { it.code < 128 }) null else key
        }
    }
}
