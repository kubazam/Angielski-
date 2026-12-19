package pl.angielski.app

import java.time.LocalDate

/** Luźne, praktyczne tematy codziennych rozmów. Każdego dnia jeden. */
object Topics {
    private val list = listOf(
        "Ordering food and drinks in a café",
        "Weekend plans",
        "Talking about your job",
        "Asking for directions in a city",
        "At the doctor's",
        "Shopping for clothes and returning something",
        "Hobbies and free time",
        "Booking a hotel room",
        "Small talk with a neighbour",
        "Your favourite films and series",
        "Planning a holiday",
        "At the airport",
        "Cooking and recipes",
        "Sport and staying fit",
        "Talking about family",
        "Renting a flat",
        "A problem with your phone or internet",
        "Meeting someone new at a party",
        "Weather and seasons",
        "Public transport",
        "Making an appointment by phone",
        "At the restaurant: complaining politely",
        "Your daily routine",
        "Childhood memories",
        "Technology in everyday life",
        "Money and budgeting",
        "Going to the gym",
        "Pets and animals",
        "Music and concerts",
        "Celebrations and holidays",
        "Asking a colleague for help",
        "Car problems and the mechanic",
        "Healthy habits",
        "Travelling by train",
        "Books and podcasts",
        "Giving and receiving compliments",
        "Making plans with a friend",
        "Talking about your town",
        "A job interview",
        "Cycling and outdoor activities"
    )

    fun today(): String = list[LocalDate.now().dayOfYear % list.size]
}
