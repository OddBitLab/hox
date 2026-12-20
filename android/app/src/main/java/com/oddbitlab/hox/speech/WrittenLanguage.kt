package com.oddbitlab.hox.speech

import java.util.Locale

private val writtenWordPattern = Regex("""[\p{L}\p{M}]+(?:['’][\p{L}\p{M}]+)*""")
private val elisionPattern = Regex(
    """(?<!\p{L})(jusqu|lorsqu|puisqu|quelqu|qu|un|[ldjcnmst])['’](?=\p{L})""", RegexOption.IGNORE_CASE)
private val compoundedQue = setOf("jusqu", "lorsqu", "puisqu")
private val spaces = Regex("\\s+")

/** The written language the transcript itself reads as, among Automatic's [candidates] (the keyboard's first).
 * Counts closed-class words and apostrophe elisions, case-insensitively and as whole words. An item used by
 * several candidates counts for none of them, so "on", "a", "me", "son" or German/French "des" never decide;
 * when only one candidate uses it, it is evidence in that comparison. When the grammatical count has no
 * winner, a short list of everyday words decides short messages ("Call me tomorrow", "Bonne nuit"); with no
 * evidence at all the first candidate wins, exactly the keyboard's language keeping precedence. */
internal fun writtenLanguage(text: String, candidates: List<DictationLanguage>): DictationLanguage {
    val choices = candidates.distinct()
    val first = choices.firstOrNull() ?: return DictationLanguage.English
    if (text.isBlank() || choices.size == 1) return first
    return decideWrittenLanguage(text, choices) ?: everydayLanguage(text, choices) ?: first
}

/** [writtenLanguage]'s single clear winner, or null when there is a tie or no evidence. */
internal fun writtenLanguageWinner(text: String, candidates: List<DictationLanguage>): DictationLanguage? {
    val choices = candidates.distinct()
    val first = choices.firstOrNull() ?: return null
    if (choices.size == 1) return first
    if (text.isBlank()) return null
    return decideWrittenLanguage(text, choices)
}

private fun decideWrittenLanguage(text: String, choices: List<DictationLanguage>): DictationLanguage? {
    val counts = choices.associateWith { 0 }.toMutableMap()
    fun count(item: String, evidence: Map<DictationLanguage, Set<String>>) {
        var owner: DictationLanguage? = null
        for (choice in choices) {
            if (evidence[choice]?.contains(item) == true) {
                if (owner != null) return
                owner = choice
            }
        }
        val found = owner
        if (found != null) counts[found] = counts.getValue(found) + 1
    }
    for (match in writtenWordPattern.findAll(text)) count(normalizedWrittenWord(match.value), writtenLanguageWords)
    for (match in elisionPattern.findAll(text)) {
        val stem = normalizedWrittenWord(match.groupValues[1])
        count(if (stem in compoundedQue) "qu" else stem, writtenLanguageElisions)
    }
    val top = counts.values.max()
    val winners = choices.filter { counts.getValue(it) == top }
    return if (top > 0 && winners.size == 1) winners.single() else null
}

private fun normalizedWrittenWord(word: String) = word.lowercase(Locale.ROOT).replace('’', '\'')

/** Everyday content words for texts the closed-class count cannot read ("Call me tomorrow", "Bonne nuit"):
 * short messages are exactly the no-evidence case. Each word belongs to one language only, so a spelling
 * two candidates share still decides nothing, and a single clear winner is required. */
private val everydayWords: Map<DictationLanguage, Set<String>> = mapOf(
    DictationLanguage.English to evidence("call text thanks cool ok okay sounds good running late let know ping tomorrow"),
    DictationLanguage.French to evidence("bonne nuit bonsoir bisous bises arrive salut coucou demain"),
)

private fun everydayLanguage(text: String, choices: List<DictationLanguage>): DictationLanguage? {
    val counts = choices.associateWith { 0 }.toMutableMap()
    for (match in writtenWordPattern.findAll(text)) {
        val word = normalizedWrittenWord(match.value)
        val owners = choices.filter { everydayWords[it]?.contains(word) == true }
        if (owners.size == 1) counts[owners[0]] = counts.getValue(owners[0]) + 1
    }
    val top = counts.values.max()
    val winners = choices.filter { counts.getValue(it) == top }
    return if (top > 0 && winners.size == 1) winners.single() else null
}

private fun evidence(words: String) = words.split(spaces).filter(String::isNotEmpty).toSet()

/** Frequent closed-class words by language, plus enough homographs ("son", "car") to make a shared spelling
 * neutral when both its languages are candidates. Overlaps are deliberate: they are the only way the function knows
 * a word is shared, and count() above excludes it whenever more than one candidate in this comparison claims it. */
internal val writtenLanguageWords: Map<DictationLanguage, Set<String>> = mapOf(
    DictationLanguage.English to evidence("""
        a an the this that these those each every either neither both all any some no none few fewer less little much
        many more most several enough other others another such what which whose whatever whichever whoever whomever
        i me my mine myself we us our ours ourselves you your yours yourself yourselves he him his himself she her hers
        herself it its itself they them their theirs themselves one ones someone somebody something anyone anybody
        anything everyone everybody everything nobody nothing
        and or nor but yet so for because since although though if unless until till while whilst whereas when whenever
        where wherever whether as than then therefore thus hence however moreover furthermore nevertheless nonetheless
        otherwise instead meanwhile like
        of to in on at by from with without into onto upon over under above below beneath underneath across along among
        amongst around round about against after before behind between beyond through throughout during inside outside
        near beside besides toward towards within out off up down away back past per via despite except excepting
        including concerning regarding following amid amidst
        am is are was were be been being do does did done doing have has had having can could will would shall should
        may might must ought need dare used
        not no yes here there now then once twice always never ever often sometimes usually already still just only
        even also too very quite rather almost nearly really perhaps maybe probably possibly certainly definitely again
        else together apart forth indeed please well son car ma
        i'm i've i'd i'll you're you've you'd you'll he's she's it's we're we've they're they've that's there's here's
        what's where's when's why's how's isn't aren't wasn't weren't don't doesn't didn't haven't hasn't hadn't can't
        couldn't won't wouldn't shouldn't shan't mustn't mightn't needn't ain't gonna gotta wanna let's
    """),
    DictationLanguage.Spanish to evidence("""
        el la los las un una unos unas de del al lo le les este ese aquel esta esa aquella estos esos aquellos estas
        esas aquellas esto eso aquello cada cada uno cual cuales cuál cuáles cuyo cuya cuyos cuyas tanto tanta tantos
        tantas todo toda todos todas otro otra otros otras mismo misma mismos mismas alguno alguna algunos algunas
        ninguno ninguna ningunos ningunas varios varias mucho mucha muchos muchas poco poca pocos pocas más menos
        yo me mí conmigo nosotros nosotras nos tú te ti contigo usted ustedes él ella ellos ellas se sí consigo mi mis
        tu tus su sus nuestro nuestra nuestros nuestras vuestro vuestra vuestros vuestras suyo suya suyos suyas mío mía
        míos mías tuyo tuya tuyos tuyas
        y o u e ni pero mas porque pues como si aunque cuando donde adonde mientras ya que así entonces luego
        en a ante bajo cabe con contra desde durante entre hacia hasta mediante para por según sin so sobre tras
        versus vía
        soy eres es somos sois son era eras éramos erais eran seré serás será seremos seréis serán sería serías seríamos
        seríais serían sea seas seamos seáis sean sido siendo ser
        estoy estás está estamos estáis están estaba estabas estábamos estabais estaban estaré estarás estará estaremos
        estaréis estarán estaría estarías estaríamos estaríais estarían esté estés estemos estéis estén estado estando estar
        he has ha hemos habéis han había habías habíamos habíais habían habré habrás habrá habremos habréis habrán
        habría habrías habríamos habríais habrían haya hayas hayamos hayáis hayan habido habiendo haber hay
        voy vas va vamos vais van ir puedo puedes puede podemos podéis pueden podía podíamos podían podré podrá podrán
        podría podrían poder debo debes debe debemos debéis deben deber quiero quieres quiere queremos queréis quieren
        quería querían querría querrían querer hago haces hace hacemos hacéis hacen hacer
        no sí muy muy más menos tanto tan también tampoco ya aún todavía siempre nunca jamás aquí ahí allí ahora entonces
        así apenas casi quizá quizás acaso bien mal mejor peor solo solamente incluso además después antes hoy ayer mañana
    """),
    DictationLanguage.German to evidence("""
        der die das dem den des ein eine einen einem einer eines kein keine keinen keinem keiner keines dieser diese dieses
        jener jene jenes jeder jede jedes alle manche viele wenige einige mehrere solche welcher welche welches was
        ich mich mir mein meine meiner meines meinem meinen du dich dir dein deine deiner deines deinem deinen er ihn
        ihm sein seine seiner seines seinem seinen sie ihr ihre ihrer ihres ihrem ihren es wir uns unser unsere unserer
        unseres unserem unseren ihr euch euer eure eurer eures eurem euren man einer einem einen etwas nichts niemand
        jemand jemandem jemanden
        und oder aber denn sondern als wie wenn dass ob obwohl während bevor nachdem seitdem bis weil da damit sodass
        falls sofern sowohl weder entweder indem ohne dass außer dass je nachdem deshalb daher sonst nämlich jedoch
        trotzdem außerdem dann
        in an auf aus bei von zu nach mit ohne um durch für gegen über unter vor hinter neben zwischen seit wegen trotz
        innerhalb außerhalb entlang gegenüber ab bis hinsichtlich mittels
        bin bist ist sind seid war warst waren wart gewesen sein werde wirst wird werden werdet wurde wurdest wurden
        wurdet würde würdest würden würdet habe hast hat haben habt hatte hattest hatten hattet hätte hättest hätten
        hättet kann kannst können könnt könnte könntest könnten könntet muss musst müssen müsst musste musstest mussten
        musstet müsste müsstest müssten müsstet soll sollst sollen sollt sollte solltest sollten solltet will willst
        wollen wollt wollte wolltest wollten wolltet darf darfst dürfen dürft durfte durftest durften durftet dürfte
        dürften mag magst mögen mögt mochte mochten möchte möchten
        nicht ja doch nur auch schon noch sehr hier da dort dann jetzt heute gestern morgen wieder immer nie oft manchmal
        vielleicht wirklich fast bereits gerade eben so mehr weniger viel ganz ziemlich bald heute nun mal ebenfalls
    """),
    DictationLanguage.Norwegian to evidence("""
        en et ei den det de denne dette disse hver hvert alle noen ingen noe enhver annen annet andre slik slikt slikt
        hvilken hvilket hvilke samme hele halve begge mye lite få flere flest flere mange
        jeg meg min mitt mine du deg din ditt dine han ham hans hun henne hennes det dens dets vi oss vår vårt våre dere
        deres de dem seg selv hverandre noen noe ingen ingenting
        og eller men fordi at hvis om når da mens før etter siden enn slik som derfor likevel imidlertid dessuten også
        enten verken både
        i på av til med uten over under mellom gjennom omkring rundt bak foran fra inn ut opp ned mot ved blant langs
        etter før siden omkring
        er var vært være blir ble bli blitt skal skulle kan kunne vil ville må måtte bør burde får fått ha har hadde hatt
        ikke ja nei jo bare nå da her der hvor hvorfor hvordan hva hvem hvis aldri alltid ofte kanskje virkelig nesten
        igjen allerede veldig litt mer mest mindre minst snart straks sammen videre
    """),
    DictationLanguage.French to evidence("""
        le la les un une des du de à au aux ce cet cette ces certain certains certaine certaines chaque plusieurs
        quelque quelques quel quelle quels quelles aucun aucune tout toute tous toutes autre autres même mêmes maint
        maints mainte maintes lequel laquelle lesquels lesquelles auquel auxquels auxquelles duquel desquels desquelles
        je me moi tu te toi il lui elle nous vous ils eux elles on se soi y en celui celle ceux celles ceci cela ça mien
        mienne miens miennes tien tienne tiens tiennes sien sienne siens siennes nôtre vôtre nôtres vôtres leur leurs
        mon ma mes ton ta tes son sa ses notre nos votre vos
        et ou mais donc car or ni que qui quoi dont où quand lorsque puisque comme si parce avant bien quoique depuis
        pendant alors tandis sinon cependant néanmoins pourtant toutefois ensuite enfin pourquoi comment combien
        dans sur sous avec sans pour par chez vers entre après contre malgré selon voici voilà hors excepté sauf
        concernant envers jusque autour derrière devant près loin parmi dedans dehors dessus dessous
        est es suis sommes êtes sont étais était étions étiez étaient serai seras sera serons serez seront serais serait
        serions seriez seraient sois soit soyons soyez été étant être
        ai as a avons avez ont avais avait avions aviez avaient aurai auras aura aurons aurez auront aurais aurait
        aurions auriez auraient aie aies ait ayons ayez ayant eu avoir
        vais vas va allons allez vont allé aller peux peut pouvons pouvez peuvent pouvais pouvait pourrai pourras pourra
        pourrons pourrez pourront pourrais pourrait pourrions pourriez pourraient dois doit devons devez doivent devais
        devait devrai devras devra devrons devrez devront devrais devrait devrions devriez devraient veux veut voulons
        voulez veulent voulais voulait voudrai voudras voudra voudrons voudrez voudront voudrais voudrait voudrions
        voudriez voudraient faut fallait faudra faudrait fallu fais fait faisons faites font faire
        ne pas plus jamais toujours souvent parfois quelquefois encore déjà bientôt ici là très trop assez bien mal mieux
        moins beaucoup peu presque vraiment maintenant oui non aussi également seulement plutôt vite ensemble certainement
        probablement merci aujourd'hui
    """),
    DictationLanguage.Italian to evidence("""
        il lo la i gli le un uno una dei degli delle dello della alcuni alcune alcuno alcuna questo questa
        questi queste quello quella quelli quelle ciò tale tali tanto tanta tanti tante tutto tutta tutti tutte altro
        altra altri altre stesso stessa stessi stesse ogni qualche qualsiasi quale quali certo certa certi certe
        io me mi tu te ti lui lei noi voi loro si ci vi ne egli ella esso essa essi esse mio mia miei mie tuo tua tuoi
        tue suo sua suoi sue nostro nostra nostri nostre vostro vostra vostri vostre proprio propria propri proprie
        e ed o od oppure ma però poiché perché come se quando mentre dove che chi cui affinché benché sebbene purché
        quindi dunque perciò allora inoltre tuttavia cioè ossia sia sia che anzi neanche nemmeno neppure
        a da di in con su per tra fra prima dopo sopra sotto dentro fuori verso contro senza durante mediante presso
        lungo oltre eccetto salvo
        sono sei è siamo siete sono era eri eravamo eravate erano sarò sarai sarà saremo sarete saranno sarei saresti
        sarebbe saremmo sareste sarebbero sia siate siano stato stata stati state essendo essere ho hai ha abbiamo avete
        hanno avevo avevi aveva avevamo avevate avevano avrò avrai avrà avremo avrete avranno avrei avresti avrebbe
        avremmo avreste avrebbero abbia abbiate abbiano avuto avendo avere vado vai va andiamo andate vanno andare posso
        puoi può possiamo potete possono potere devo devi deve dobbiamo dovete devono dovere voglio vuoi vuole vogliamo
        volete vogliono volere faccio fai fa facciamo fate fanno fare
        non sì più meno molto poco tanto troppo sempre mai spesso ancora già qui qua lì là ora adesso poi anche solo
        soltanto davvero quasi forse certamente probabilmente bene male meglio peggio insieme presto subito oggi ieri domani
    """),
    DictationLanguage.Dutch to evidence("""
        de het een deze dit die dat welke welk elk elke iedere alle sommige enkele vele weinige andere ander
        geen zulk zulke zo'n meerdere beide
        ik mij me mijn jij je jou jouw u hij hem zijn zij ze haar wij we ons onze jullie hen hun zichzelf mezelf jezelf
        zich iedereen iemand niemand iets niets alles men
        en of maar want omdat als wanneer terwijl toen dat of zodat opdat hoewel althans indien tenzij voordat nadat
        zodra aangezien doordat zowel noch hetzij dus daarom daardoor echter trouwens bovendien vervolgens
        in op aan bij van voor na over onder tussen door naar met zonder tijdens tegen uit tot sinds rond binnen buiten
        boven beneden langs tegenover achter
        ben bent is zijn was waren geweest zijn word wordt worden geworden zullen zal zult zal zullen zou zouden kan kunt
        kunnen kon konden heb hebt heeft hebben had hadden hebben moet moeten moest moesten wil wilt willen wilde wilden
        mag mogen mocht mochten hoeven hoef hoeft hoeven
        niet geen ja nee wel ook nog nu dan hier daar waar wanneer waarom hoe wat wie wiens wier altijd nooit vaak soms
        al nog steeds alweer weer bijna echt heel erg zeer meer meest minder minst beetje samen apart meteen straks vandaag
        gisteren morgen misschien waarschijnlijk zeker
    """),
    DictationLanguage.Portuguese to evidence("""
        o a os as um uma uns umas ao aos à às do da dos das no na nos nas num numa nuns numas pelo pela pelos pelas
        este esta estes estas esse essa esses essas aquele aquela aqueles aquelas isto isso aquilo todo toda todos todas
        outro outra outros outras mesmo mesma mesmos mesmas algum alguma alguns algumas nenhum nenhuma qualquer quaisquer
        cada ambos ambas certo certa certos certas vários várias tanto tanta tantos tantas
        eu me mim comigo tu te ti contigo ele ela eles elas você vocês nós nos connosco convosco se si consigo lhe lhes
        meu minha meus minhas teu tua teus tuas seu sua seus suas nosso nossa nossos nossas vosso vossa vossos vossas
        dele dela deles delas
        e ou mas nem porque pois que como se quando onde enquanto embora ainda que porquanto portanto contudo todavia
        então assim conforme caso desde que já que por isso ou seja além disso no entanto
        a ante após até com contra de desde em entre para perante por sem sob sobre trás através segundo conforme durante
        mediante exceto salvo junto perto longe dentro fora acima abaixo antes depois
        sou és é somos sois são era eras éramos éreis eram fui foi fomos foram serei será seremos serão seria seriam seja
        sejam sido sendo ser estou estás está estamos estão estava estavam estavam estiver estiverem estar tenho tens tem
        temos têm tinha tinham teria teriam tenha tenham tido ter hei há havemos hão havia haviam haverá haveriam haja
        havido haver vou vais vai vamos vão ir posso podes pode podemos podem poder devo deves deve devemos devem dever
        quero queres quer queremos querem querer faço fazes faz fazemos fazem fazer
        não sim muito pouco mais menos tão tanto também nunca sempre já ainda aqui aí ali lá agora então assim apenas só
        inclusive quase talvez certamente provavelmente bem mal melhor pior bastante demasiado hoje ontem amanhã depois
    """),
    DictationLanguage.Polish to evidence("""
        ten ta to te ci tego tej tym tą tych tamten tamta tamto tamci tamte każdy każda każde wszyscy wszystkie wszystko
        jaki jaka jakie jacy który która które którzy czyj czyja czyje kilka kilku kilkoro niektóre niektórzy żaden żadna
        żadne żadnych inny inna inne inni sam sama same sami taki taka takie tacy wiele wielu mało niewiele więcej mniej
        ja mnie mi moją mojego moja moje moi ty ciebie ci tobie twój twoja twoje twoi on jego go niego
        mu jemu ona jej niej ono oni one my nas nam wy was wam się siebie sobie swój swoja swoje swoi nasz nasza
        nasze wasz wasza wasze ich im nich nimi
        i oraz a ale lecz lub albo ani czy że jeśli jeżeli kiedy gdy ponieważ bo dlatego więc zatem jednak jednakże
        natomiast chociaż choć mimo że podczas gdy zanim dopóki póki jak jakby czyli albowiem toteż przecież właśnie
        w do na o po za nad pod przed przez przy bez dla od do ze z u ku wzdłuż wobec między pomiędzy zamiast oprócz
        pomimo wokół dokoła obok przeciw przeciwko wewnątrz zewnątrz
        jest jestem jesteś jesteśmy jesteście są był była było byli były będę będziesz będzie będziemy będziecie będą
        być miał miała miało mieli miały mam masz mamy macie mają mieć mogę możesz może możemy możecie mogą móc muszę
        musisz musi musimy musicie muszą musieć chcę chcesz chce chcemy chcecie chcą chcieć powinien powinna powinno
        powinni powinny
        nie tak już jeszcze też także tylko właśnie bardzo tutaj tu tam gdzie kiedy jak dlaczego zawsze nigdy często
        czasami czasem teraz potem wtedy znowu znów wciąż nadal prawie naprawdę może chyba pewnie razem osobno dzisiaj
        dziś wczoraj jutro
    """),
    DictationLanguage.Russian to evidence("""
        и в во не на что он она оно они я ты мы вы с со к по за из у о об от до для как но да или а же ли то это этот
        эта это эти тот та те весь вся всё все каждый каждая каждое каждые который которая которое которые какой какая
        какое какие чей чья чьё чьи сам сама само сами другой другая другое другие такой такая такое такие некоторые
        несколько много мало больше меньше более менее один одна одно одни два две три четыре
        меня мне мной мой моя моё мои тебя тебе тобой твой твоя твоё твои его ему им её ей их им ними нас нам нами вас
        вам вами себя себе собой свой своя своё свои наш наша наше наши ваш ваша ваше ваши кто кого кому кого кем что
        чего чему чем никто ничто никого ничего некто нечто все всё
        да нет ни также тоже только даже именно ещё уже всегда никогда часто иногда теперь сейчас тогда здесь тут там где
        куда когда почему зачем сколько насколько очень почти совсем совершенно действительно наверное возможно может
        быть нельзя можно нужно надо должен должна должно должны
        быть был была было были есть буду будешь будет будем будете будут есть быть имею имеешь имеет имеем имеете имеют
        могу можешь может можем можете могут мочь хочу хочешь хочет хотим хотите хотят хотеть должен должна должны
        перед после через между среди вокруг около возле рядом против вместо кроме благодаря вокруг внутри вне снаружи
        вдоль мимо около среди
    """),
    DictationLanguage.Hungarian to evidence("""
        a az egy ez ezek az azok minden mindegyik néhány sok kevés több kevesebb más ugyanaz ilyen olyan melyik mely
        én engem nekem enyém te téged neked tiéd ő őt neki övé mi minket nekünk miénk ti titeket nektek tiétek ők őket
        nekik övék maga maguk ön önök senki semmi valaki valami mindenki
        és vagy de hogy ha mint mert ezért azért viszont azonban pedig vagyis tehát akkor amikor míg miután mielőtt
        óta amíg habár bár annak ellenére
        ban ben ba be on en ön ra re ról ről ból ből tól től hoz hez höz nak nek ig val vel át at ettől ettől óta alatt
        felett mögött előtt után között mellett nélkül szerint ellen felé felé miatt helyett ellenére közül felé
        van vannak volt voltak lesz leszek leszel leszünk lesztek lesznek lenni vagyok vagy vagyunk vagytok lett lettem
        lettél lettünk lettetek lehet lehetett tud tudok tudsz tudunk tudtok tudnak kell kellene akar akarok akarsz
        akarunk akartok akarnak
        nem igen igenis csak már még nagyon itt ott hol mikor miért hogyan mennyi mindig soha gyakran néha most akkor
        újra ismét majdnem talán biztosan együtt külön ma tegnap holnap
    """),
    DictationLanguage.Swedish to evidence("""
        en ett den det de denna detta dessa varje alla några ingen inget ingen någon mycket lite få fler flest många
        annan annat andra samma sådan sådant vilken vilket vilka
        jag mig min mitt mine du dig din ditt dina han honom hans hon henne hennes den det dess vi oss vår vårt våra ni
        er er ert era de dem deras sig själv varandra någon något ingen ingenting alla allt
        och eller men för att om när då medan innan efter eftersom än så därför ändå emellertid dessutom också antingen
        varken både fast fastän trots att så att
        i på av till med utan över under mellan genom omkring runt bakom framför från in ut upp ner mot vid bland längs
        efter före sedan bredvid trots enligt
        är var varit vara blir blev blivit bli ska skulle kan kunde vill ville måste bör borde får fick ha har hade haft
        inte ja nej jo bara nu då här där var varför hur vad vem vars aldrig alltid ofta ibland redan ännu mycket lite
        mer mest mindre minst snart strax tillsammans verkligen nästan nästan kanske säkert idag igår imorgon
    """),
    DictationLanguage.Turkish to evidence("""
        bir bu şu o bunlar şunlar onlar her herkes hiç hiçbir bazı birkaç çok az daha en başka aynı böyle şöyle öyle
        ben beni bana benim sen seni sana senin o onu ona onun biz bizi bize bizim siz sizi size sizin onları onlara
        kendi kendisi kim kimse kimseye ne nerede nereye neden niçin nasıl ne kadar
        ve veya ya da ama fakat ancak çünkü ki eğer ise ne zaman iken önce sonra için gibi kadar göre kadar dolayı
        bu yüzden o yüzden ancak yani hem hem de ya ya da
        de da ile için gibi kadar göre önce sonra içinde üzerinde altında arasında yanında karşısında hakkında boyunca
        karşı rağmen beri doğru
        oldu olacak oluyor olmak değil değilim değilsin değiliz değilsiniz değiller var yok varmış yokmuş imiş olabilir
        olmalı olmalıyım olmalısın olmalıyız istiyorum istiyorsun istiyor istiyoruz istiyorlar yapabilir yapabilirim
        yapabilirsin yapabiliriz gerek gerekir gerekli geliyor geldi gelecek gidiyor gitti gidecek
        değil evet hayır sadece yalnızca şimdi sonra burada orada nerede her zaman hiç sık sık bazen şimdi hemen tekrar
        neredeyse belki kesinlikle birlikte ayrı bugün dün yarın çok daha en az pek gayet oldukça
    """),
)

/** Apostrophe elisions counted separately because they are not whole words. French is the multilingual model's
 * important case; Italian's shared ones cancel when Italian is a candidate too. Straight and curly apostrophes both
 * match [elisionPattern]. */
private val writtenLanguageElisions: Map<DictationLanguage, Set<String>> = mapOf(
    DictationLanguage.French to setOf("l", "d", "qu", "j", "c", "n", "m", "t", "s", "quelqu"),
    DictationLanguage.Italian to setOf("l", "d", "c", "n", "un"),
)
