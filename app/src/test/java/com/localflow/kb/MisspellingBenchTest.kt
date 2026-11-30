package com.localflow.kb

import org.junit.Test

/** Real-world human misspellings (not synthetic keyboard slips): can the keyboard get to the intended word? */
class MisspellingBenchTest {
    private val pairs = """
definately definitely|seperate separate|occured occurred|recieve receive|untill until|wich which|beleive believe|adress address|tommorow tomorrow|freind friend
goverment government|enviroment environment|neccessary necessary|accomodate accommodate|embarass embarrass|wierd weird|calender calendar|cemetary cemetery|collegue colleague|comittee committee
concious conscious|dissapear disappear|existance existence|foriegn foreign|gaurd guard|harrass harass|immediatly immediately|independant independent|knowlege knowledge|liason liaison
maintainance maintenance|millenium millennium|noticable noticeable|occassion occasion|persistant persistent|posession possession|prefered preferred|publically publicly|recomend recommend|refered referred
relevent relevant|succesful successful|supercede supersede|thier their|truely truly|unfortunatly unfortunately|vaccuum vacuum|wether whether|signifcant significant|significent significant
signficant significant|sucess success|sincerly sincerely|resturant restaurant|restaraunt restaurant|buisness business|begining beginning|comming coming|writting writing|diffrent different
intresting interesting|probaly probably|probly probably|realy really|thourgh through|tounge tongue|wensday wednesday|febuary february|arguement argument|athiest atheist
basicly basically|bizzare bizarre|catagory category|commited committed|completly completely|concensus consensus|curiousity curiosity|decieve deceive|desparate desperate|develope develop
dilemna dilemma|effecient efficient|equiptment equipment|excercise exercise|experiance experience|explaination explanation|familar familiar|finaly finally|gratefull grateful|greatful grateful
happend happened|heighth height|hieght height|humourous humorous|ignorence ignorance|imediately immediately|inteligence intelligence|lenght length|lisence license|mispell misspell
neice niece|ocurrence occurrence|parliment parliament|percieve perceive|potatos potatoes|privelege privilege|pronounciation pronunciation|questionaire questionnaire|rythm rhythm|secratary secretary
sieze seize|speach speech|strenght strength|tendancy tendency|tyrany tyranny|vegatable vegetable|visable visible|yeild yield|accross across|agressive aggressive
apparantly apparently|appearence appearance|awfull awful|beautifull beautiful|becuase because|becasue because|bussiness business|concieve conceive|conveniant convenient|definate definite
dependant dependent|disapoint disappoint|enought enough|exagerate exaggerate|fourty forty|guidence guidance|hapiness happiness|hygene hygiene|independance independence|interupt interrupt
labratory laboratory|mathmatics mathematics|mischievious mischievous|nessesary necessary|occurance occurrence|oppurtunity opportunity|orignal original|peice piece|plesant pleasant|relize realize
reccomend recommend|religous religious|remeber remember|rediculous ridiculous|shedule schedule|sentance sentence|suprise surprise|truley truly|wellcome welcome|tomorow tomorrow
aquire acquire|adressing addressing|alright alright|amatuer amateur|anual annual|apropriate appropriate|assistent assistant|bankrupcy bankruptcy|buisy busy|cheif chief
""".trim().split(Regex("[|\n]")).map { it.trim().split(" ") }.filter { it.size == 2 && it[0] != it[1] }

    @Test fun bench() {
        val lm = TestLm.lm; val p = TestLm.predictor()
        var n = 0; var top1 = 0; var top2 = 0; var applied = 0; var appliedWrong = 0; var shown = 0
        val miss = ArrayList<String>(); val wrongFix = ArrayList<String>()
        val inVocab = ArrayList<String>()
        for ((wrong, right) in pairs) {
            if (!lm.contains(right)) continue
            if (lm.contains(wrong)) { inVocab += wrong; n += 2; continue }      // a misspelling the model thinks is a real word is never corrected: count it as a failure
            for (prefix in listOf("", "this is very ")) {
                n++
                val st = p.strip(prefix + wrong)
                val center = st.items.getOrNull(st.primary)?.insert?.lowercase()
                val all = st.items.filter { it.kind != Sug.Kind.LITERAL }.map { it.insert.lowercase() }
                if (center == right) top1++
                if (right in all) shown++
                if (all.take(2).contains(right) || center == right) top2++
                val fix = p.autocorrect(prefix + wrong)
                if (fix != null) { if (fix.replacement.lowercase() == right) applied++ else { appliedWrong++; if (wrongFix.size < 10) wrongFix.add("$wrong->${fix.replacement}($right)") } }
                else if (miss.size < 25 && prefix.isEmpty()) miss.add("$wrong(${right}) strip=${st.items.map { it.display }}")
            }
        }
        println("MISSPELL n=$n autocorrectApplied=%.1f%% appliedWrong=%.1f%% centerIsRight=%.1f%% rightShownInBar=%.1f%%".format(100.0 * applied / n, 100.0 * appliedWrong / n, 100.0 * top1 / n, 100.0 * shown / n))
        if (System.getenv("TUNE") != "1") println("MISSPELL wrongFixes=$wrongFix")
        if (System.getenv("TUNE") != "1") println("MISSPELL notApplied=$miss")
    }
}
