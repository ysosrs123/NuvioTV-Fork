package com.nuvio.tv.livetv.sports

import java.text.Normalizer
import java.util.Locale

/**
 * Every league and sport the Sports page knows. ESPN's free feed covers most of them (scores,
 * logos, team colors, US networks); sports it doesn't cover are found in your own TV guide.
 */
object SportsCatalog {

    private val US = setOf("US")
    private val UK = setOf("UK", "IE")
    private val NA = setOf("US", "CA")
    private val EVERYWHERE = League.ALL_REGIONS

    val leagues: List<League> = listOf(
        // ---- American football
        League("football/nfl", Sport.AMERICAN_FOOTBALL, "NFL", "NFL", "football/nfl", guideWords = listOf("NFL"),
            regions = EVERYWHERE, minutes = 195, color = 0xFF013369),
        League("football/college-football", Sport.AMERICAN_FOOTBALL, "College Football", "NCAAF", "football/college-football",
            guideWords = listOf("College Football", "NCAA Football", "NCAAF", "CFB"), regions = NA, minutes = 210,
            schoolNames = true, espnQuery = "&groups=80", color = 0xFF1E3A5F),
        // ---- Basketball
        League("basketball/nba", Sport.BASKETBALL, "NBA", "NBA", "basketball/nba", guideWords = listOf("NBA"),
            regions = EVERYWHERE, minutes = 150, color = 0xFF1D428A),
        League("basketball/wnba", Sport.BASKETBALL, "WNBA", "WNBA", "basketball/wnba", guideWords = listOf("WNBA"),
            regions = NA, minutes = 120, color = 0xFFC8102E),
        League("basketball/mens-college-basketball", Sport.BASKETBALL, "Men's College Basketball", "NCAAM",
            "basketball/mens-college-basketball", guideWords = listOf("College Basketball", "NCAA Basketball", "NCAAM"),
            regions = US, minutes = 125, schoolNames = true, espnQuery = "&groups=50", color = 0xFF2B4C7E),
        League("basketball/womens-college-basketball", Sport.BASKETBALL, "Women's College Basketball", "NCAAW",
            "basketball/womens-college-basketball", guideWords = listOf("Women's College Basketball", "NCAAW"),
            regions = US, minutes = 125, schoolNames = true, espnQuery = "&groups=50", color = 0xFF5B3A8C),
        // ---- Hockey and baseball
        League("hockey/nhl", Sport.HOCKEY, "NHL", "NHL", "hockey/nhl", guideWords = listOf("NHL"),
            regions = setOf("US", "CA", "OTHER"), minutes = 160, color = 0xFF111111),
        League("baseball/mlb", Sport.BASEBALL, "MLB", "MLB", "baseball/mlb", guideWords = listOf("MLB", "Baseball"),
            regions = setOf("US", "CA", "OTHER"), minutes = 185, color = 0xFF002D72),
        // ---- Football (soccer)
        League("soccer/eng.1", Sport.FOOTBALL, "Premier League", "EPL", "soccer/eng.1", guideWords = listOf("Premier League", "EPL"),
            regions = EVERYWHERE, minutes = 115, color = 0xFF3D195B),
        League("soccer/eng.2", Sport.FOOTBALL, "Championship", "EFL", "soccer/eng.2", guideWords = listOf("Championship", "EFL"),
            regions = UK, minutes = 115, color = 0xFF1C2C5B),
        League("soccer/eng.3", Sport.FOOTBALL, "League One", "L1", "soccer/eng.3", guideWords = listOf("League One", "EFL"),
            regions = UK, minutes = 115, color = 0xFF1C2C5B),
        League("soccer/eng.4", Sport.FOOTBALL, "League Two", "L2", "soccer/eng.4", guideWords = listOf("League Two", "EFL"),
            regions = UK, minutes = 115, color = 0xFF1C2C5B),
        League("soccer/eng.fa", Sport.FOOTBALL, "FA Cup", "FA CUP", "soccer/eng.fa", guideWords = listOf("FA Cup"),
            regions = UK, minutes = 125, color = 0xFF7A0019),
        League("soccer/eng.league_cup", Sport.FOOTBALL, "Carabao Cup", "EFL CUP", "soccer/eng.league_cup",
            guideWords = listOf("Carabao Cup", "EFL Cup", "League Cup"), regions = UK, minutes = 125, color = 0xFF00563F),
        League("soccer/sco.1", Sport.FOOTBALL, "Scottish Premiership", "SPFL", "soccer/sco.1",
            guideWords = listOf("Scottish Premiership", "SPFL"), regions = UK, minutes = 115, color = 0xFF2B2D7A),
        League("soccer/eng.w.1", Sport.FOOTBALL, "Women's Super League", "WSL", "soccer/eng.w.1",
            guideWords = listOf("Women's Super League", "WSL"), regions = UK, minutes = 115, color = 0xFF2C1E5A),
        League("soccer/uefa.champions", Sport.FOOTBALL, "Champions League", "UCL", "soccer/uefa.champions",
            guideWords = listOf("Champions League", "UCL"), regions = EVERYWHERE, minutes = 120, color = 0xFF0B1E5B),
        League("soccer/uefa.europa", Sport.FOOTBALL, "Europa League", "UEL", "soccer/uefa.europa",
            guideWords = listOf("Europa League", "UEL"), regions = setOf("UK", "IE", "US", "OTHER"), minutes = 120, color = 0xFFF26522),
        League("soccer/uefa.europa.conf", Sport.FOOTBALL, "Conference League", "UECL", "soccer/uefa.europa.conf",
            guideWords = listOf("Conference League", "UECL"), regions = UK, minutes = 120, color = 0xFF00A859),
        League("soccer/esp.1", Sport.FOOTBALL, "LaLiga", "LALIGA", "soccer/esp.1", guideWords = listOf("LaLiga", "La Liga"),
            regions = EVERYWHERE, minutes = 115, color = 0xFFEE3524),
        League("soccer/ita.1", Sport.FOOTBALL, "Serie A", "SERIE A", "soccer/ita.1", guideWords = listOf("Serie A"),
            regions = setOf("UK", "IE", "US", "AU", "OTHER"), minutes = 115, color = 0xFF024494),
        League("soccer/ger.1", Sport.FOOTBALL, "Bundesliga", "BUNDES", "soccer/ger.1", guideWords = listOf("Bundesliga"),
            regions = setOf("UK", "IE", "US", "AU", "OTHER"), minutes = 115, color = 0xFFD20515),
        League("soccer/fra.1", Sport.FOOTBALL, "Ligue 1", "LIGUE 1", "soccer/fra.1", guideWords = listOf("Ligue 1"),
            regions = setOf("UK", "IE", "OTHER"), minutes = 115, color = 0xFF091C3E),
        League("soccer/usa.1", Sport.FOOTBALL, "MLS", "MLS", "soccer/usa.1", guideWords = listOf("MLS"),
            regions = NA, minutes = 115, color = 0xFF001F5B),
        League("soccer/usa.nwsl", Sport.FOOTBALL, "NWSL", "NWSL", "soccer/usa.nwsl", guideWords = listOf("NWSL"),
            regions = US, minutes = 115, color = 0xFF0A2240),
        League("soccer/mex.1", Sport.FOOTBALL, "Liga MX", "LIGA MX", "soccer/mex.1", guideWords = listOf("Liga MX"),
            regions = US, minutes = 115, color = 0xFF1A7F3C),
        // ---- International (national teams: following one covers all of these)
        League("soccer/fifa.world", Sport.FOOTBALL, "World Cup", "WORLD CUP", "soccer/fifa.world",
            guideWords = listOf("World Cup", "FIFA World Cup"), regions = EVERYWHERE, minutes = 120, color = 0xFF56042C, national = true),
        League("soccer/uefa.euro", Sport.FOOTBALL, "European Championship", "EURO", "soccer/uefa.euro",
            guideWords = listOf("European Championship", "UEFA Euro"), regions = setOf("UK", "IE", "OTHER"), minutes = 120, color = 0xFF143CDB, national = true),
        League("soccer/uefa.nations", Sport.FOOTBALL, "Nations League", "UNL", "soccer/uefa.nations",
            guideWords = listOf("Nations League"), regions = setOf("UK", "IE", "OTHER"), minutes = 120, color = 0xFF0E1B4D, national = true),
        League("soccer/fifa.worldq.uefa", Sport.FOOTBALL, "World Cup Qualifying (Europe)", "WCQ", "soccer/fifa.worldq.uefa",
            guideWords = listOf("World Cup Qualifier", "World Cup Qualifying"), regions = setOf("UK", "IE", "OTHER"), minutes = 120, color = 0xFF56042C, national = true),
        League("soccer/uefa.euroq", Sport.FOOTBALL, "Euro Qualifying", "EURO Q", "soccer/uefa.euroq",
            guideWords = listOf("Euro Qualifier", "European Qualifier"), regions = setOf("UK", "IE", "OTHER"), minutes = 120, color = 0xFF143CDB, national = true),
        League("soccer/fifa.friendly", Sport.FOOTBALL, "International Friendlies", "FRIENDLY", "soccer/fifa.friendly",
            guideWords = listOf("International Friendly"), regions = emptySet(), minutes = 120, color = 0xFF33415C, national = true),
        League("soccer/fifa.worldq.concacaf", Sport.FOOTBALL, "World Cup Qualifying (CONCACAF)", "WCQ", "soccer/fifa.worldq.concacaf",
            guideWords = listOf("World Cup Qualifier", "World Cup Qualifying"), regions = NA, minutes = 120, color = 0xFF56042C, national = true),
        League("soccer/concacaf.nations.league", Sport.FOOTBALL, "CONCACAF Nations League", "CNL", "soccer/concacaf.nations.league",
            guideWords = listOf("Nations League"), regions = NA, minutes = 120, color = 0xFF002F6C, national = true),
        League("soccer/concacaf.gold", Sport.FOOTBALL, "Gold Cup", "GOLD CUP", "soccer/concacaf.gold",
            guideWords = listOf("Gold Cup"), regions = NA, minutes = 120, color = 0xFFB8860B, national = true),
        League("soccer/conmebol.america", Sport.FOOTBALL, "Copa América", "COPA", "soccer/conmebol.america",
            guideWords = listOf("Copa America"), regions = setOf("US", "OTHER"), minutes = 120, color = 0xFF003DA5, national = true),
        // ESPN lists all NRL clubs (plus the two State of Origin sides), with badges.
        League("rugby-league/3", Sport.RUGBY_LEAGUE, "NRL", "NRL", "rugby-league/3",
            guideWords = listOf("NRL", "Australian National Rugby League", "National Rugby League"),
            regions = EVERYWHERE, minutes = 110, color = 0xFF008844),
        // ---- Rugby union internationals (ESPN; national teams: following England covers all of these)
        League("rugby/180659", Sport.RUGBY, "Six Nations", "6N", "rugby/180659",
            guideWords = listOf("Six Nations", "6 Nations"), regions = setOf("UK", "IE", "OTHER"), minutes = 110, color = 0xFF0A2463, national = true),
        League("rugby/289234", Sport.RUGBY, "Rugby Test Matches", "TESTS", "rugby/289234",
            guideWords = listOf("Summer Tour", "Rugby Union", "Test Match", "Lions Tour"),
            regions = setOf("UK", "IE", "AU", "OTHER"), minutes = 110, color = 0xFF1B4332, national = true),
        League("rugby/244293", Sport.RUGBY, "The Rugby Championship", "TRC", "rugby/244293",
            guideWords = listOf("Rugby Championship"), regions = setOf("AU", "OTHER"), minutes = 110, color = 0xFF002B5C, national = true),
        League("rugby/164205", Sport.RUGBY, "Rugby World Cup", "RWC", "rugby/164205",
            guideWords = listOf("Rugby World Cup"), regions = setOf("UK", "IE", "AU", "US", "OTHER"), minutes = 110, color = 0xFF0B4F2E, national = true),
        League("rugby/17567", Sport.RUGBY, "Nations Championship", "NATIONS", "rugby/17567",
            guideWords = listOf("Nations Championship", "Autumn Nations", "Autumn Internationals"), regions = setOf("UK", "IE", "AU", "OTHER"), minutes = 110, color = 0xFF14213D, national = true),
        rug("289237", "Women's Rugby World Cup", "WRWC", listOf("Women's Rugby World Cup"), color = 0xFF6A1B4D, women = true, national = true),
        // ---- Rugby union clubs
        rug("267979", "Premiership Rugby", "PREM", listOf("Premiership Rugby", "Gallagher Prem", "Gallagher Premiership"), setOf("UK", "IE"), 0xFF00205B),
        rug("270557", "United Rugby Championship", "URC", listOf("United Rugby Championship", "URC"), setOf("UK", "IE"), 0xFF0E2A47),
        rug("271937", "Champions Cup", "EPCR", listOf("Champions Cup", "Investec Champions Cup"), setOf("UK", "IE", "OTHER"), 0xFF0A1F44),
        rug("272073", "Challenge Cup", "CHALL", listOf("Challenge Cup", "EPCR Challenge Cup"), color = 0xFF2E4057),
        rug("270559", "Top 14", "TOP 14", listOf("Top 14"), setOf("OTHER"), 0xFF003F87),
        rug("242041", "Super Rugby Pacific", "SUPER", listOf("Super Rugby"), setOf("AU"), 0xFF00395D),
        rug("270563", "NPC (New Zealand)", "NPC", listOf("NPC", "Bunnings NPC", "Mitre 10 Cup"), setOf("AU"), 0xFF111111),
        rug("270555", "Currie Cup", "CURRIE", listOf("Currie Cup"), color = 0xFF006400),
        rug("289262", "Major League Rugby", "MLR", listOf("Major League Rugby", "MLR"), setOf("US"), 0xFF0B2545),
        // ---- Aussie rules
        League("australian-football/afl", Sport.AUSSIE_RULES, "AFL", "AFL", "australian-football/afl", guideWords = listOf("AFL", "Aussie Rules"),
            regions = setOf("AU"), minutes = 150, color = 0xFF01285E),
        // ---- More football (soccer): followable everywhere, in All Events where they're watched
        soc("eng.5", "National League", "NL", listOf("National League", "Vanarama National League"), UK, 0xFF2C3E50),
        soc("eng.trophy", "EFL Trophy", "EFL TR", listOf("EFL Trophy", "Vertu Trophy"), color = 0xFF1C2C5B),
        soc("eng.w.fa", "Women's FA Cup", "WFA", listOf("Women's FA Cup"), color = 0xFF7A0019),
        soc("eng.w.league_cup", "Women's League Cup", "WLC", listOf("Women's League Cup", "Subway Cup"), color = 0xFF2C1E5A),
        soc("sco.2", "Scottish Championship", "SCO 2", listOf("Scottish Championship"), color = 0xFF2B2D7A),
        soc("sco.tennents", "Scottish Cup", "SCO CUP", listOf("Scottish Cup"), UK, 0xFF1F3A93),
        soc("sco.cis", "Scottish League Cup", "SCO LC", listOf("Scottish League Cup", "Premier Sports Cup"), UK, 0xFF2B2D7A),
        soc("uefa.wchampions", "Women's Champions League", "UWCL", listOf("Women's Champions League", "UWCL"), setOf("UK", "IE", "US"), 0xFF0B1E5B),
        soc("esp.2", "LaLiga 2", "LALIGA2", listOf("LaLiga 2", "LaLiga Hypermotion", "Segunda"), color = 0xFFEE3524),
        soc("ita.2", "Serie B", "SERIE B", listOf("Serie B"), color = 0xFF024494),
        soc("ger.2", "2. Bundesliga", "BUNDES2", listOf("2. Bundesliga", "Bundesliga 2"), color = 0xFFD20515),
        soc("fra.2", "Ligue 2", "LIGUE 2", listOf("Ligue 2"), color = 0xFF091C3E),
        soc("ned.1", "Eredivisie", "ERE", listOf("Eredivisie"), setOf("OTHER"), 0xFFE4002B),
        soc("por.1", "Primeira Liga", "POR", listOf("Primeira Liga", "Liga Portugal"), setOf("OTHER"), 0xFF003D7C),
        soc("bel.1", "Belgian Pro League", "BEL", listOf("Pro League", "Jupiler Pro League"), color = 0xFF1A1A1A),
        soc("tur.1", "Süper Lig", "TUR", listOf("Super Lig", "Süper Lig"), color = 0xFFE30A17),
        soc("gre.1", "Greek Super League", "GRE", listOf("Greek Super League"), color = 0xFF0D5EAF),
        soc("aut.1", "Austrian Bundesliga", "AUT", listOf("Austrian Bundesliga"), color = 0xFFED2939),
        soc("den.1", "Danish Superliga", "DEN", listOf("Superliga"), color = 0xFFC8102E),
        soc("swe.1", "Allsvenskan", "SWE", listOf("Allsvenskan"), color = 0xFF005293),
        soc("nor.1", "Eliteserien", "NOR", listOf("Eliteserien"), color = 0xFFBA0C2F),
        soc("rus.1", "Russian Premier League", "RUS", listOf("Russian Premier League"), color = 0xFF2B2D7A),
        soc("ksa.1", "Saudi Pro League", "SPL", listOf("Saudi Pro League", "Roshn Saudi League"), color = 0xFF006C35),
        soc("esp.copa_del_rey", "Copa del Rey", "CDR", listOf("Copa del Rey"), color = 0xFFAA151B),
        soc("ger.dfb_pokal", "DFB-Pokal", "POKAL", listOf("DFB-Pokal", "DFB Pokal", "German Cup"), color = 0xFF1A1A1A),
        soc("ita.coppa_italia", "Coppa Italia", "COPPA", listOf("Coppa Italia"), color = 0xFF009246),
        soc("fra.coupe_de_france", "Coupe de France", "CDF", listOf("Coupe de France"), color = 0xFF002395),
        soc("ned.cup", "KNVB Cup", "KNVB", listOf("KNVB Cup", "KNVB Beker"), color = 0xFFE4002B),
        soc("por.taca.portugal", "Taça de Portugal", "TACA", listOf("Taca de Portugal", "Taça de Portugal"), color = 0xFF003D7C),
        soc("uefa.super_cup", "UEFA Super Cup", "SUPER C", listOf("UEFA Super Cup", "Super Cup"), color = 0xFF0B1E5B),
        soc("eng.charity", "Community Shield", "SHIELD", listOf("Community Shield"), color = 0xFF7A0019),
        soc("fifa.cwc", "Club World Cup", "CWC", listOf("Club World Cup"), color = 0xFF56042C),
        soc("bra.1", "Brasileirão", "BRA", listOf("Brasileirao", "Brasileirão", "Serie A Brazil"), setOf("OTHER"), 0xFF009C3B),
        soc("arg.1", "Liga Profesional (Argentina)", "ARG", listOf("Liga Profesional", "Argentine"), setOf("OTHER"), 0xFF75AADB),
        soc("col.1", "Colombian Primera A", "COL", listOf("Primera A", "Liga BetPlay"), color = 0xFFFCD116),
        soc("chi.1", "Chilean Primera", "CHI", listOf("Chilean Primera"), color = 0xFFD52B1E),
        soc("conmebol.libertadores", "Copa Libertadores", "LIBERT", listOf("Copa Libertadores", "Libertadores"), setOf("US", "OTHER"), 0xFF1D1D1B),
        soc("conmebol.sudamericana", "Copa Sudamericana", "SUDAM", listOf("Copa Sudamericana", "Sudamericana"), color = 0xFF1D3C8F),
        soc("usa.usl.1", "USL Championship", "USL", listOf("USL Championship", "USL"), setOf("US"), 0xFF002F6C),
        soc("usa.usl.l1", "USL League One", "USL1", listOf("USL League One"), color = 0xFF002F6C),
        soc("usa.w.usl.1", "USL Super League", "USLS", listOf("USL Super League"), color = 0xFF5B2C6F),
        soc("usa.open", "U.S. Open Cup", "USOC", listOf("U.S. Open Cup", "US Open Cup"), setOf("US"), 0xFFB22234),
        soc("concacaf.champions", "CONCACAF Champions Cup", "CCC", listOf("Champions Cup", "Concacaf Champions"), setOf("US"), 0xFF002F6C),
        soc("concacaf.leagues.cup", "Leagues Cup", "LGS CUP", listOf("Leagues Cup"), setOf("US"), 0xFF001F5B),
        soc("mex.w.1", "Liga MX Femenil", "MX FEM", listOf("Liga MX Femenil"), color = 0xFF1A7F3C),
        soc("jpn.1", "J1 League", "J1", listOf("J1 League", "J.League"), color = 0xFFC8102E),
        soc("chn.1", "Chinese Super League", "CSL", listOf("Chinese Super League"), color = 0xFFDE2910),
        soc("ind.1", "Indian Super League", "ISL", listOf("Indian Super League", "ISL"), color = 0xFFFF9933),
        soc("aus.1", "A-League Men", "ALM", listOf("A-League"), setOf("AU"), 0xFF0E2D5A),
        soc("aus.w.1", "A-League Women", "ALW", listOf("A-League Women"), setOf("AU"), 0xFF0E2D5A),
        soc("afc.champions", "AFC Champions League Elite", "ACL", listOf("AFC Champions League"), color = 0xFF003876),
        soc("caf.champions", "CAF Champions League", "CAF CL", listOf("CAF Champions League"), color = 0xFF006233),
        soc("rsa.1", "South African Premiership", "PSL", listOf("Betway Premiership", "South African Premiership"), color = 0xFF007A4D),
        // Women's internationals: their own countries list (the Lionesses, the USWNT…)
        soc("fifa.wwc", "Women's World Cup", "WWC", listOf("Women's World Cup"), color = 0xFF56042C, women = true, national = true),
        soc("uefa.weuro", "Women's Euro", "WEURO", listOf("Women's Euro", "Women's European Championship"), color = 0xFF143CDB, women = true, national = true),
        soc("uefa.w.nations", "Women's Nations League", "WUNL", listOf("Women's Nations League"), color = 0xFF0E1B4D, women = true, national = true),
        soc("fifa.friendly.w", "Women's International Friendlies", "W FRIEND", listOf("Women's International", "Women's Friendly"), color = 0xFF33415C, women = true, national = true),
        // ---- More basketball, hockey, American football, baseball
        League("basketball/nba-development", Sport.BASKETBALL, "NBA G League", "G LEAGUE", "basketball/nba-development",
            guideWords = listOf("G League"), regions = emptySet(), minutes = 130, color = 0xFF002B5C),
        League("basketball/nbl", Sport.BASKETBALL, "NBL (Australia)", "NBL", "basketball/nbl",
            guideWords = listOf("NBL"), regions = setOf("AU"), minutes = 130, color = 0xFF1A1A1A),
        League("hockey/mens-college-hockey", Sport.HOCKEY, "Men's College Hockey", "NCAAH", "hockey/mens-college-hockey",
            guideWords = listOf("College Hockey", "NCAA Hockey"), regions = emptySet(), minutes = 160, schoolNames = true, color = 0xFF2B4C7E),
        League("football/cfl", Sport.AMERICAN_FOOTBALL, "CFL", "CFL", "football/cfl",
            guideWords = listOf("CFL", "Grey Cup"), regions = setOf("CA"), minutes = 195, color = 0xFFC8102E),
        League("football/ufl", Sport.AMERICAN_FOOTBALL, "UFL", "UFL", "football/ufl",
            guideWords = listOf("UFL"), regions = emptySet(), minutes = 190, color = 0xFF0B2545),
        League("baseball/college-baseball", Sport.BASEBALL, "College Baseball", "NCAAB", "baseball/college-baseball",
            guideWords = listOf("College Baseball", "NCAA Baseball"), regions = emptySet(), minutes = 190, schoolNames = true, color = 0xFF2B4C7E),
        League("volleyball/womens-college-volleyball", Sport.VOLLEYBALL, "Women's College Volleyball", "NCAAV", "volleyball/womens-college-volleyball",
            guideWords = listOf("College Volleyball", "NCAA Volleyball"), regions = emptySet(), minutes = 120, schoolNames = true, color = 0xFF5B3A8C),
        League("volleyball/mens-college-volleyball", Sport.VOLLEYBALL, "Men's College Volleyball", "NCAAV", "volleyball/mens-college-volleyball",
            guideWords = listOf("Men's College Volleyball", "NCAA Men's Volleyball"), minutes = 120, schoolNames = true),
        League("field-hockey/womens-college-field-hockey", Sport.OTHER, "Women's College Field Hockey", "NCAAFH", "field-hockey/womens-college-field-hockey",
            guideWords = listOf("College Field Hockey", "NCAA Field Hockey"), minutes = 100, schoolNames = true),
        League("water-polo/mens-college-water-polo", Sport.OTHER, "Men's College Water Polo", "NCAAWP", "water-polo/mens-college-water-polo",
            guideWords = listOf("Men's College Water Polo", "NCAA Men's Water Polo"), minutes = 90, schoolNames = true),
        League("water-polo/womens-college-water-polo", Sport.OTHER, "Women's College Water Polo", "NCAAWP", "water-polo/womens-college-water-polo",
            guideWords = listOf("Women's College Water Polo", "NCAA Women's Water Polo"), minutes = 90, schoolNames = true),
        League("lacrosse/pll", Sport.LACROSSE, "Premier Lacrosse League", "PLL", "lacrosse/pll",
            guideWords = listOf("Premier Lacrosse", "PLL"), regions = emptySet(), minutes = 120, color = 0xFF111111),
        League("lacrosse/nll", Sport.LACROSSE, "National Lacrosse League", "NLL", "lacrosse/nll",
            guideWords = listOf("National Lacrosse League", "NLL"), regions = emptySet(), minutes = 150, color = 0xFF1D3C8F),
        // ---- More events
        League("mma/pfl", Sport.FIGHTING, "PFL", "PFL", "mma/pfl", LeagueKind.EVENT, guideWords = listOf("PFL", "Professional Fighters League"),
            regions = emptySet(), minutes = 240, color = 0xFF111111),
        League("racing/nascar-secondary", Sport.RACING, "NASCAR O'Reilly Series", "NXS", "racing/nascar-secondary", LeagueKind.EVENT,
            guideWords = listOf("O'Reilly Auto Parts Series", "Xfinity Series"), regions = emptySet(), minutes = 150, color = 0xFF007AC2),
        League("racing/nascar-truck", Sport.RACING, "NASCAR Truck Series", "TRUCKS", "racing/nascar-truck", LeagueKind.EVENT,
            guideWords = listOf("Truck Series"), regions = emptySet(), minutes = 120, color = 0xFF007AC2),
        League("golf/liv", Sport.GOLF, "LIV Golf", "LIV", "golf/liv", LeagueKind.EVENT, guideWords = listOf("LIV Golf"),
            regions = emptySet(), minutes = 300, color = 0xFF111111),
        League("golf/champions-tour", Sport.GOLF, "PGA Tour Champions", "CHAMPS", "golf/champions-tour", LeagueKind.EVENT,
            guideWords = listOf("PGA Tour Champions"), regions = emptySet(), minutes = 300, color = 0xFF003865),
        // ---- Fighting
        League("mma/ufc", Sport.FIGHTING, "UFC", "UFC", "mma/ufc", LeagueKind.EVENT, guideWords = listOf("UFC"),
            regions = EVERYWHERE, minutes = 300, color = 0xFFD20A0A),
        League("guide/boxing", Sport.FIGHTING, "Boxing", "BOXING", guideWords = listOf("Boxing"), regions = EVERYWHERE,
            guideOnly = true, fixtureSlug = "boxing", kind = LeagueKind.EVENT, color = 0xFF7A1F1F),
        // ---- Wrestling (from the guide: weekly shows and big events)
        League("guide/wwe", Sport.WRESTLING, "WWE", "WWE",
            guideWords = listOf("WWE", "SmackDown", "Monday Night Raw", "WWE Raw", "NXT", "WrestleMania", "Royal Rumble", "SummerSlam", "Survivor Series"),
            regions = EVERYWHERE, guideOnly = true, kind = LeagueKind.EVENT, minutes = 120, color = 0xFF1C1C1C, liveByDefault = true),
        League("guide/aew", Sport.WRESTLING, "AEW", "AEW",
            guideWords = listOf("AEW", "AEW Dynamite", "AEW Collision", "AEW Rampage", "All Elite Wrestling"),
            regions = EVERYWHERE, guideOnly = true, kind = LeagueKind.EVENT, minutes = 120, color = 0xFF8C6D1F, liveByDefault = true),
        League("guide/wrestling", Sport.WRESTLING, "Wrestling", "WRESTLING", guideWords = listOf("TNA Wrestling", "TNA iMPACT", "NJPW", "Wrestling"),
            regions = setOf("US", "CA", "UK", "OTHER"), guideOnly = true, kind = LeagueKind.EVENT, color = 0xFF3A3A3A),
        // ---- Racing
        League("racing/f1", Sport.RACING, "Formula 1", "F1", "racing/f1", LeagueKind.EVENT,
            guideWords = listOf("Formula 1", "Formula One", "F1"), regions = EVERYWHERE, minutes = 120, color = 0xFFE10600),
        League("racing/nascar-premier", Sport.RACING, "NASCAR Cup", "NASCAR", "racing/nascar-premier", LeagueKind.EVENT,
            guideWords = listOf("NASCAR"), regions = US, minutes = 210, color = 0xFF007AC2),
        League("racing/irl", Sport.RACING, "IndyCar", "INDY", "racing/irl", LeagueKind.EVENT, guideWords = listOf("IndyCar"),
            regions = US, minutes = 180, color = 0xFF1E1E1E),
        League("guide/motogp", Sport.RACING, "MotoGP", "MOTOGP", guideWords = listOf("MotoGP"), regions = setOf("UK", "IE", "AU", "OTHER"),
            guideOnly = true, fixtureSlug = "motogp", kind = LeagueKind.EVENT, color = 0xFF231F20),
        // ---- Golf and tennis
        League("golf/pga", Sport.GOLF, "PGA Tour", "PGA", "golf/pga", LeagueKind.EVENT, guideWords = listOf("PGA Tour", "Golf"),
            regions = EVERYWHERE, minutes = 360, color = 0xFF003865),
        League("golf/eur", Sport.GOLF, "DP World Tour", "DPWT", "golf/eur", LeagueKind.EVENT, guideWords = listOf("DP World Tour", "Golf"),
            regions = setOf("UK", "IE", "OTHER"), minutes = 360, color = 0xFF0A1F44),
        League("golf/lpga", Sport.GOLF, "LPGA Tour", "LPGA", "golf/lpga", LeagueKind.EVENT, guideWords = listOf("LPGA"),
            regions = US, minutes = 300, color = 0xFF00205B),
        League("tennis/atp", Sport.TENNIS, "ATP Tour", "ATP", "tennis/atp", LeagueKind.EVENT, guideWords = listOf("ATP", "Tennis"),
            regions = EVERYWHERE, minutes = 600, color = 0xFF003A70),
        League("tennis/wta", Sport.TENNIS, "WTA Tour", "WTA", "tennis/wta", LeagueKind.EVENT, guideWords = listOf("WTA", "Tennis"),
            regions = EVERYWHERE, minutes = 600, color = 0xFF6A1B9A),
        // ---- Found in your guide (ESPN doesn't cover these)
        InternationalCricket.league,
        *CricketAustralia.leagues.toTypedArray(),
        League("cricket/19430", Sport.CRICKET, "Test Matches", "TESTS", "cricket/19430",
            guideWords = listOf("Test Cricket", "Test Matches", "ICC World Test Championship"),
            minutes = 7200, national = true, color = 0xFF163D2A),
        League("cricket/8048", Sport.CRICKET, "IPL", "IPL", "cricket/8048",
            guideWords = listOf("IPL", "Indian Premier League"), minutes = 240, color = 0xFF1B3C73),
        League("guide/motorsport", Sport.RACING, "All Motorsport", "MOTORSPORT",
            guideWords = listOf("Motorsport", "Motor Sport", "Motor Racing"),
            kind = LeagueKind.EVENT, guideOnly = true),
        League("guide/rugby-union", Sport.RUGBY, "Rugby Union", "RUGBY",
            guideWords = listOf("Rugby Union"),
            regions = setOf("UK", "IE", "AU", "OTHER"), guideOnly = true, fixtureSlug = "rugby-union", kind = LeagueKind.EVENT, color = 0xFF0B4F2E),
        League("guide/rugby-league", Sport.RUGBY_LEAGUE, "Rugby League", "RL",
            guideWords = listOf("Rugby League", "Super League", "NRL", "Challenge Cup", "State of Origin"),
            regions = setOf("UK", "AU", "OTHER"), guideOnly = true, fixtureSlug = "rugby-league", kind = LeagueKind.EVENT, color = 0xFF1D3C8F),
        League("guide/cricket", Sport.CRICKET, "Cricket", "CRICKET",
            guideWords = listOf("Cricket", "Test Match", "The Ashes", "IPL", "T20", "The Hundred", "ODI"),
            // The external cricket calendar contains incorrect Ashes seasons/dates. Use actual
            // guide listings until a reliable fixture source is available.
            regions = setOf("UK", "IE", "AU", "OTHER"), guideOnly = true, kind = LeagueKind.EVENT, color = 0xFF0E5A3A),
        League("guide/darts", Sport.DARTS, "Darts", "DARTS", guideWords = listOf("Darts"),
            regions = setOf("UK", "IE", "AU", "OTHER"), guideOnly = true, fixtureSlug = "darts", kind = LeagueKind.EVENT, color = 0xFF0F3D2E),
        League("guide/snooker", Sport.SNOOKER, "Snooker", "SNOOKER", guideWords = listOf("Snooker"),
            regions = setOf("UK", "IE", "OTHER"), guideOnly = true, fixtureSlug = "snooker", kind = LeagueKind.EVENT, color = 0xFF145A32),
        League("guide/horse-racing", Sport.HORSE_RACING, "Horse Racing", "RACING",
            guideWords = listOf("Horse Racing", "ITV Racing", "Racing TV", "Live Racing"),
            regions = setOf("UK", "IE", "AU", "OTHER"), guideOnly = true, fixtureSlug = "horse-racing", kind = LeagueKind.EVENT, color = 0xFF5D4037),
        League("guide/cycling", Sport.CYCLING, "Cycling", "CYCLING", guideWords = listOf("Cycling", "Tour de France", "Giro", "Vuelta"),
            regions = setOf("UK", "IE", "OTHER"), guideOnly = true, fixtureSlug = "cycling", kind = LeagueKind.EVENT, color = 0xFFF2C200)
    )

    private val byId by lazy { (leagues + SportsProviderCoverage.leagues).associateBy { it.id } }
    fun league(id: String): League? = league(id, extraById)
    internal fun scheduleLeague(id: String): League? = league(id, scheduleById)
    private fun league(id: String, extra: Map<String, League>): League? = byId[id] ?: extra[id] ?: SportsTaxonomy.leagueById[id]
        ?: if (id.startsWith("taxonomy/legacy/")) SportsTaxonomy.wholeSportLeagues.firstOrNull { it.id == id } else null

    /**
     * Leagues that arrive with the data rather than being built in: non-league football from
     * the nuvio-data files (ids "tsdb/<TheSportsDB id>"). Set when that data loads.
     */
    private val _extra = kotlinx.coroutines.flow.MutableStateFlow<List<League>>(emptyList())
    val extraFlow: kotlinx.coroutines.flow.StateFlow<List<League>> = _extra
    val extra: List<League> get() = _extra.value
    @Volatile private var extraById: Map<String, League> = emptyMap()

    private var mappingLeagues = emptyList<League>()
    @Volatile private var scheduleById = emptyMap<String, League>()

    @Synchronized fun setExtra(list: List<League>) {
        scheduleById = list.associateBy { it.id }
        updateExtra()
    }

    @Synchronized internal fun setMappingLeagues(list: List<League>) {
        if (mappingLeagues == list) return
        mappingLeagues = list
        updateExtra()
    }

    private fun updateExtra() {
        val combined = (scheduleById.values + mappingLeagues).distinctBy { it.id }
        extraById = combined.associateBy { it.id }
        _extra.value = combined
    }

    /** Every league, built in and from the data. */
    val all: List<League> get() = (leagues + SportsProviderCoverage.leagues + extra + SportsTaxonomy.leagues).distinctBy { it.id }

    fun browseOrdered(s: SportsSettings): List<League> = SportsCompetitions.browse(ordered(s))

    private val UEFA_CLUB = listOf("soccer/uefa.champions", "soccer/uefa.europa", "soccer/uefa.europa.conf")
    private val EURO_MORE = setOf("soccer/ned.1", "soccer/por.1", "soccer/bel.1", "soccer/tur.1", "soccer/gre.1", "soccer/aut.1", "soccer/den.1", "soccer/swe.1", "soccer/nor.1")
    /** A club's own country's cups. */
    private val DOMESTIC_CUPS = mapOf(
        "soccer/esp.1" to listOf("soccer/esp.copa_del_rey"), "soccer/esp.2" to listOf("soccer/esp.copa_del_rey"),
        "soccer/ger.1" to listOf("soccer/ger.dfb_pokal"), "soccer/ger.2" to listOf("soccer/ger.dfb_pokal"),
        "soccer/ita.1" to listOf("soccer/ita.coppa_italia"), "soccer/ita.2" to listOf("soccer/ita.coppa_italia"),
        "soccer/fra.1" to listOf("soccer/fra.coupe_de_france"), "soccer/fra.2" to listOf("soccer/fra.coupe_de_france"),
        "soccer/ned.1" to listOf("soccer/ned.cup"), "soccer/por.1" to listOf("soccer/por.taca.portugal"),
        "soccer/usa.1" to listOf("soccer/usa.open", "soccer/concacaf.champions", "soccer/concacaf.leagues.cup"),
        "soccer/mex.1" to listOf("soccer/concacaf.champions", "soccer/concacaf.leagues.cup"),
        "soccer/usa.usl.1" to listOf("soccer/usa.open"), "soccer/usa.usl.l1" to listOf("soccer/usa.open"),
        "soccer/bra.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana"),
        "soccer/arg.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana"),
        "soccer/col.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana"),
        "soccer/chi.1" to listOf("soccer/conmebol.libertadores", "soccer/conmebol.sudamericana"),
        "soccer/jpn.1" to listOf("soccer/afc.champions"), "soccer/ksa.1" to listOf("soccer/afc.champions"),
        "soccer/chn.1" to listOf("soccer/afc.champions"), "soccer/aus.1" to listOf("soccer/afc.champions"),
        "soccer/rsa.1" to listOf("soccer/caf.champions"),
        "rugby/267979" to listOf("rugby/271937", "rugby/272073"), "rugby/270557" to listOf("rugby/271937", "rugby/272073"),
        "rugby/270559" to listOf("rugby/271937", "rugby/272073")
    )
    private val EURO_TOP = setOf("soccer/esp.1", "soccer/ita.1", "soccer/ger.1", "soccer/fra.1", "soccer/sco.1") + UEFA_CLUB

    /**
     * The other competitions a team followed in [leagueId] plays in: a country's every
     * international competition; an English club's European games and cups; a club from another
     * top European league, its European games.
     */
    fun relatedLeagues(leagueId: String): List<String> {
        val l = league(leagueId) ?: return emptyList()
        val out = when {
            leagueId == InternationalCricket.LEAGUE_ID -> all.filter { InternationalCricket.includes(it) }.map { it.id }
            l.national -> leagues.filter { it.national && it.nationalGroup == l.nationalGroup }.map { it.id }
            leagueId.startsWith("soccer/eng.w") -> listOf("soccer/eng.w.fa", "soccer/eng.w.league_cup", "soccer/uefa.wchampions")
            leagueId in setOf("soccer/eng.2", "soccer/eng.3", "soccer/eng.4", "soccer/eng.5") ->
                listOf("soccer/eng.fa", "soccer/eng.league_cup", "soccer/eng.trophy")
            leagueId.startsWith("soccer/eng.") ->
                UEFA_CLUB + listOf("soccer/eng.fa", "soccer/eng.league_cup", "soccer/uefa.super_cup", "soccer/eng.charity", "soccer/fifa.cwc")
            leagueId.startsWith("soccer/sco.") -> UEFA_CLUB + listOf("soccer/sco.tennents", "soccer/sco.cis")
            else -> (if (leagueId in EURO_TOP || leagueId in EURO_MORE) UEFA_CLUB + listOf("soccer/uefa.super_cup", "soccer/fifa.cwc") else emptyList()) +
                DOMESTIC_CUPS[leagueId].orEmpty()
        }
        return out.filter { it != leagueId }
    }

    /**
     * Leagues whose team ids are shared: ESPN's football (soccer) competitions all use the same
     * club and country ids; the non-league files use TheSportsDB's. Other sports: the league itself.
     */
    fun teamFamily(leagueId: String): String = when {
        leagueId.startsWith("tsdb/") -> "tsdb"
        leagueId.startsWith("soccer/") -> "soccer"
        // ESPN's rugby competitions share team ids too (England is 1 in all of them).
        leagueId.startsWith("rugby/") -> "rugby"
        leagueId.startsWith("lacrosse/") -> "lacrosse"
        else -> leagueId
    }

    /** The TV's country, as a Sports region. */
    fun deviceRegion(): String = when (Locale.getDefault().country.uppercase()) {
        "US", "PR" -> "US"
        "GB", "UK" -> "UK"
        "IE" -> "IE"
        "CA" -> "CA"
        "AU", "NZ" -> "AU"
        else -> "OTHER"
    }

    fun regionOf(s: SportsSettings): String = s.region.ifBlank { deviceRegion() }

    val regions: List<Pair<String, String>> = listOf(
        "US" to "United States",
        "UK" to "United Kingdom",
        "IE" to "Ireland",
        "CA" to "Canada",
        "AU" to "Australia & New Zealand",
        "OTHER" to "Somewhere else"
    )

    fun regionName(code: String): String = regions.firstOrNull { it.first == code }?.second ?: code

    /**
     * In All Events: the region's leagues (anything you follow is added on top, see
     * SportsRepository.activeLeagues).
     */
    fun shown(league: League, s: SportsSettings): Boolean = regionOf(s) in league.regions

    /** Leagues in the order the region cares about them. */
    fun ordered(s: SportsSettings): List<League> {
        val region = regionOf(s)
        val first: List<Sport> = when (region) {
            "UK", "IE" -> listOf(Sport.FOOTBALL, Sport.RUGBY, Sport.CRICKET, Sport.DARTS, Sport.SNOOKER, Sport.RACING, Sport.FIGHTING, Sport.WRESTLING, Sport.GOLF, Sport.TENNIS)
            "AU" -> listOf(Sport.AUSSIE_RULES, Sport.RUGBY_LEAGUE, Sport.RUGBY, Sport.CRICKET, Sport.FOOTBALL, Sport.BASKETBALL)
            "CA" -> listOf(Sport.HOCKEY, Sport.AMERICAN_FOOTBALL, Sport.BASKETBALL, Sport.BASEBALL)
            else -> listOf(Sport.AMERICAN_FOOTBALL, Sport.BASKETBALL, Sport.BASEBALL, Sport.HOCKEY, Sport.FOOTBALL)
        }
        return all.sortedWith(compareBy<League> { l ->
            first.indexOf(l.sport).let { if (it < 0) 100 + l.sport.ordinal else it }
        }.thenBy { browsePriority(it) }.thenByDescending { shown(it, s) })
    }

    /** Keep provider-backed entries in the picker; preserve all IDs for saved follows and matching. */
    internal fun uniqueBrowseLeagues(candidates: List<League>): List<League> {
        val seen = mutableSetOf<Pair<Sport, String>>()
        return candidates.sortedBy { if (it.espnPath != null) 0 else if (it.id.startsWith("taxonomy/")) 2 else 1 }
            .filter { league ->
                val aliases = if (league.id.startsWith("taxonomy/"))
                    SportsTaxonomy.byId[league.id.removePrefix("taxonomy/")]?.aliases.orEmpty()
                        .filterNot { it.contextual }.map { it.term } else emptyList()
                val names = (listOf(league.name, league.short) + aliases).map { norm(it).trim() }.filter { it.isNotBlank() }
                    .map { league.sport to it }
                if (names.any { it in seen }) false else { seen.addAll(names); true }
            }
    }

    /** Main competitions precede regional suggestions and broad guide categories. Stable IDs
     * keep existing follows and category exclusions intact. */
    private val browseFirst = mapOf(
        Sport.AUSSIE_RULES to listOf("australian-football/afl"),
        Sport.RUGBY_LEAGUE to listOf("rugby-league/3"),
        Sport.FOOTBALL to listOf("soccer/eng.1"),
        Sport.RACING to listOf("racing/f1", "guide/motogp", "racing/nascar-premier", "racing/irl",
            "racing/nascar-secondary", "racing/nascar-truck"),
        Sport.AMERICAN_FOOTBALL to listOf("football/nfl"),
        Sport.BASKETBALL to listOf("basketball/nba"),
        Sport.HOCKEY to listOf("hockey/nhl"),
        Sport.BASEBALL to listOf("baseball/mlb", "taxonomy/baseball.mlb-postseason-events.world-series"),
        Sport.CRICKET to listOf(
            InternationalCricket.LEAGUE_ID,
            "taxonomy/cricket.tests-first-class.test-cricket",
            "taxonomy/cricket.odi-one-day.odi-internationals",
            "taxonomy/cricket.t20-internationals.t20-internationals",
            "taxonomy/cricket.franchise-t20-leagues.ipl",
            "taxonomy/cricket.franchise-t20-leagues.bbl",
            "taxonomy/cricket.franchise-t20-leagues.the-hundred"
        )
    )

    private fun browsePriority(league: League): Int = browseFirst[league.sport]?.map(SportsCompetitions::canonicalId)
        ?.indexOf(SportsCompetitions.canonicalId(league.id))
        ?.takeIf { it >= 0 } ?: 100

    /** The sports in the region's order. */
    fun sportsOrder(s: SportsSettings): List<Sport> = ordered(s).map { it.sport }.distinct()

    // ESPN supplies only nicknames for NRL. Club names verified against nrl.com/clubs;
    // unknown/new team IDs keep the provider's name. IDs remain ESPN's throughout.
    private val nrlClubNames = mapOf(
        "289195" to "Brisbane Broncos", "289198" to "Canberra Raiders",
        "289197" to "Canterbury-Bankstown Bulldogs", "289203" to "Cronulla-Sutherland Sharks",
        "289346" to "Dolphins", "289206" to "Gold Coast Titans",
        "289196" to "Manly Warringah Sea Eagles", "289208" to "Melbourne Storm",
        "289207" to "Newcastle Knights", "289201" to "New Zealand Warriors",
        "289202" to "North Queensland Cowboys", "289194" to "Parramatta Eels",
        "289199" to "Penrith Panthers", "289205" to "South Sydney Rabbitohs",
        "289209" to "St George Illawarra Dragons", "289204" to "Sydney Roosters",
        "289200" to "Wests Tigers"
    )

    internal fun teamFullName(league: League, id: String, providerName: String): String =
        if (league.espnPath == "rugby-league/3") nrlClubNames[id] ?: providerName else providerName

    // ------------------------------------------------------------------ names, for the guide

    /**
     * Lowercase with accents, punctuation and "&" sorted out, padded with spaces so whole words
     * can be looked for with [hasWord].
     */
    /**
     * Small raised letters some guides put in titles ("ᴸᴵⱽᴱ", "ᴺᴱᵂ", "ʟɪᴠᴇ"): superscript and
     * small-capital letters, and the ordinary letter each one stands for.
     */
    private const val SMALL = "ᴬᴮᴰᴱᴳᴴᴵᴶᴷᴸᴹᴺᴼᴾᴿᵀᵁⱽᵂᵃᵇᶜᵈᵉᶠᵍʰⁱʲᵏˡᵐⁿᵒᵖʳˢᵗᵘᵛʷˣʸᶻᶦᶫᶰᶸᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘʀꜱᴛᴜᴠᴡʏᴢ⁰¹²³⁴⁵⁶⁷⁸⁹⁺"
    private const val PLAIN = "abdeghijklmnoprtuvwabcdefghijklmnoprstuvwxyzilnuabcdefghijklmnoprstuvwyz0123456789+"
    private val SMALL_RUN by lazy { Regex("[$SMALL]+(?:\\s*[$SMALL]+)*") }

    /** The word a run of small raised letters spells ("ᴸᴵⱽᴱ" -> "live"). */
    private fun plainOf(run: String): String = buildString {
        run.forEach { ch -> val i = SMALL.indexOf(ch); if (i >= 0) append(PLAIN[i]) else if (ch.isWhitespace()) append(' ') }
    }

    /** Small raised letters as ordinary ones, as their own word ("Collision ᴸᴵⱽᴱ" -> "Collision live"). */
    fun plainSmall(s: String): String =
        if (s.none { it.code > 127 && it in SMALL }) s else s.replace(SMALL_RUN) { m -> " " + plainOf(m.value) + " " }

    private val SMALL_MARKS = setOf("live", "new", "hd", "fhd", "uhd", "4k")

    /** [s] without small raised "ᴸᴵⱽᴱ", "ᴺᴱᵂ" and "ᴴᴰ" (they're marks, not part of the name). */
    fun withoutSmallMarks(s: String): String =
        if (s.none { it.code > 127 && it in SMALL }) s
        else s.replace(SMALL_RUN) { m -> if (plainOf(m.value).split(' ').filter { it.isNotBlank() }.all { it in SMALL_MARKS }) " " else m.value }
            .replace(Regex("\\s+"), " ").trim()

    fun norm(s: String): String = normalizedText(plainSmall(s), Normalizer.Form.NFD, expandAmpersands = true)

    internal fun normalizedText(s: String, form: Normalizer.Form, expandAmpersands: Boolean = false): String {
        val expanded = s
        val plain = (if (expanded.any { it.code > 127 }) Normalizer.normalize(expanded, form)
            else expanded).lowercase(Locale.ROOT)
        return buildString(plain.length + 2) {
            append(' ')
            var separated = false
            var index = 0
            while (index < plain.length) {
                val codePoint = plain.codePointAt(index)
                val c = plain[index]
                index += Character.charCount(codePoint)
                when {
                    c in 'a'..'z' || c in '0'..'9' -> {
                        if (separated && length > 1) append(' ')
                        append(c)
                        separated = false
                    }
                    c == '&' && expandAmpersands -> {
                        if (length > 1) append(' ')
                        append("and")
                        separated = true
                    }
                    codePoint > 127 && Character.getType(codePoint) in Character.NON_SPACING_MARK.toInt()..Character.COMBINING_SPACING_MARK.toInt() -> Unit
                    else -> separated = true
                }
            }
            append(' ')
        }
    }

    /** [term] (already normalized, no padding) as whole words in [normText] (from [norm]). */
    fun hasWord(normText: String, term: String): Boolean {
        if (term.isBlank()) return false
        var start = normText.indexOf(term, startIndex = 1)
        while (start >= 0) {
            val end = start + term.length
            if (end < normText.length && normText[start - 1] == ' ' && normText[end] == ' ') return true
            start = normText.indexOf(term, startIndex = start + 1)
        }
        return false
    }


    /** Words that make a show a replay or a highlights show rather than the game itself. */
    val NOT_LIVE_WORDS = listOf(
        "highlights", "replay", "classic", "classics", "rewind", "recap", "review", "reaction",
        "condensed", "mini match", "extended", "best of", "in 60", "in 90", "encore", "re air", "reair",
        "magazine", "preview show", "goals", "match of the day", "motd", "uncut", "repeat",
        "this week in", "bottom line", "untold", "vault", "biography",
        // UK guides shorten highlights ("PL: Brighton v Leeds Hlts"); re-runs of a game shown "as live".
        "hlts", "highlight", "rerun", "re run", "as live"
    )

    /** Other names guides use for teams (and the start of names that need them). */
    private val ALIASES: Map<String, List<String>> = mapOf(
        "manchester united" to listOf("man utd", "man united", "man u"),
        "manchester city" to listOf("man city"),
        "tottenham hotspur" to listOf("tottenham", "spurs"),
        "wolverhampton wanderers" to listOf("wolves", "wolverhampton"),
        "brighton and hove albion" to listOf("brighton"),
        "west ham united" to listOf("west ham"),
        "newcastle united" to listOf("newcastle"),
        "nottingham forest" to listOf("nottm forest", "nottingham f"),
        "leicester city" to listOf("leicester"),
        "leeds united" to listOf("leeds"),
        "sheffield united" to listOf("sheff utd", "sheffield utd"),
        "sheffield wednesday" to listOf("sheff wed", "sheffield wed"),
        "queens park rangers" to listOf("qpr"),
        "west bromwich albion" to listOf("west brom", "wba"),
        "afc bournemouth" to listOf("bournemouth"),
        "ipswich town" to listOf("ipswich"),
        "luton town" to listOf("luton"),
        "aston villa" to listOf("villa"),
        "crystal palace" to listOf("palace"),
        "paris saint germain" to listOf("psg", "paris sg", "paris st germain"),
        "internazionale" to listOf("inter milan", "internazionale milano"),
                "bayern munich" to listOf("bayern", "fc bayern", "bayern munchen"),
        "borussia dortmund" to listOf("dortmund", "bvb"),
        "bayer leverkusen" to listOf("leverkusen"),
        "atletico madrid" to listOf("atletico", "atleti"),
        "barcelona" to listOf("barca", "fc barcelona"),
        "celtic" to listOf("celtic fc"),
        "rangers" to listOf("rangers fc"),
        "inter miami cf" to listOf("inter miami"),
        "la galaxy" to listOf("galaxy"),
        "los angeles fc" to listOf("lafc"),
        "new york red bulls" to listOf("red bulls", "ny red bulls"),
        "new york city fc" to listOf("nycfc", "nyc fc")
    )

    /** "FC", "AFC" and similar on the end or start of names: guides often leave them off. */
    private val CLUB_BITS = Regex("""^(fc|afc|cf|sc|ac|ss|ssc|as|rc|cd|ca|sv|vfb|vfl|tsg|1 fc) | (fc|afc|cf|sc)$""")

    // Domestic cricket feeds mix state abbreviations, full names and team nicknames.
    // Keep these aliases within cricket (NSW and Queensland also play other sports).
    private val CRICKET_STATE_NAMES = listOf(
        listOf("new south wales", "nsw", "nsw blues", "new south wales blues"),
        listOf("south australia", "s australia", "sa", "south australia redbacks", "south australian redbacks", "redbacks", "west end redbacks"),
        listOf("queensland", "qld", "queensland bulls"),
        listOf("tasmania", "tas", "tasmania tigers", "tasmanian tigers"),
        listOf("victoria", "vic", "victorian bushrangers", "victoria bushrangers"),
        listOf("western australia", "w australia", "wa", "western warriors", "western australia warriors")
    )

    /**
     * How a guide might name [team]: strong names (enough on their own, with the other team) and
     * weak ones (a city: Detroit plays four sports). College teams go by their school.
     */
    fun teamNames(team: TeamInfo, league: League): Pair<List<String>, List<String>> {
        val strong = LinkedHashSet<String>()
        val weak = LinkedHashSet<String>()
        fun n(s: String?) = s?.let { norm(it).trim() }?.takeIf { it.length >= 3 }
        val full = n(team.fullName)
        full?.let { strong += it; strong += it.replace(CLUB_BITS, "").trim() }
        val nick = n(team.name)
        val loc = n(team.location)
        if (league.schoolNames) {
            loc?.let { strong += it }
            nick?.let { if (loc == null || nick != loc) weak += it }
        } else if (league.sport == Sport.FOOTBALL) {
            nick?.let { strong += it; strong += it.replace(CLUB_BITS, "").trim() }
            loc?.let { if (loc != nick) weak += it }
        } else {
            nick?.let { if (it != loc) strong += it }
            loc?.let { weak += it }
        }
        if (league.sport == Sport.RUGBY_LEAGUE) {
            listOfNotNull(full, nick).filter { it.endsWith(" rugby league") }.forEach {
                strong += it.removeSuffix(" rugby league")
            }
            if ("papua new guinea" in strong) strong += "png"
        }
        listOfNotNull(full, nick).forEach { k -> ALIASES[k]?.let { strong += it } }
        strong.removeAll { it.length < 3 }
        if (league.sport == Sport.CRICKET) {
            // Prefer spelled-out identities: South Africa can also abbreviate to SA.
            val labels = listOf(team.fullName, team.name).map { norm(it).trim() }
            val identities = labels.filter { it.length > 4 }.ifEmpty {
                labels + norm(team.abbr).trim()
            }
            CRICKET_STATE_NAMES.filter { names -> identities.any { it in names } }
                .forEach { strong += it }
        }
        weak.removeAll(strong)
        return strong.toList() to weak.toList()
    }
}

/**
 * A show's name without the date some schedules put in it: "NXT - October 20th 2026" -> "NXT",
 * "Raw: 20/10/2026" -> "Raw", "SmackDown (Oct 24, 2026)" -> "SmackDown". The card shows the date
 * anyway. A name that's only a date is left as it is.
 */
internal fun withoutAirDate(title: String): String {
    val month = """(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?"""
    val day = """\d{1,2}(?:st|nd|rd|th)?"""
    val date = listOf(
        """$month\s+$day,?\s+\d{4}""",        // October 20th 2026, Oct 20, 2026
        """$day\s+$month,?\s+\d{4}""",        // 20th October 2026
        """\d{4}-\d{2}-\d{2}""",              // 2026-10-20
        """\d{1,2}[/.]\d{1,2}[/.]\d{2,4}"""   // 20/10/2026, 10.20.26
    ).joinToString("|")
    val trailing = Regex("""\s*(?:[\-–—:|,]\s*)?\(?(?:$date)\)?\s*$""", RegexOption.IGNORE_CASE)
    val out = title.replace(trailing, "").trim().trimEnd('-', '–', '—', ':', '|', ',').trim()
    return out.ifBlank { title }
}

/**
 * A wrestling show's headline: without the promotion in front (its logo is beside it) and without
 * the episode number. A special episode's own name wins: "Collision #168 Fright Night Collision"
 * -> "Fright Night Collision", "RAW #1743" -> "RAW", "WWE Friday Night SmackDown" -> "Friday Night SmackDown".
 */
internal fun wrestlingHeadline(title: String): String {
    val t = withoutAirDate(title).replace(Regex("""(?i)^\s*(wwe|aew|tna|njpw)\s*[:\-–]?\s*"""), "").trim()
    val m = Regex("""^(.*?)\s*#\s*\d+\s*(.*)$""").find(t)
    val out = if (m != null) m.groupValues[2].trim().ifBlank { m.groupValues[1].trim() } else t
    return out.ifBlank { title }
}

private fun soc(path: String, name: String, short: String, words: List<String>, regions: Set<String> = emptySet(), color: Long = 0xFF2A2F3A, women: Boolean = false, national: Boolean = false) =
    League("soccer/$path", Sport.FOOTBALL, name, short, "soccer/$path", guideWords = words, regions = regions, minutes = if (path.contains("cup") || path.contains("copa") || path.contains("pokal") || path.contains("taca") || path.contains("coupe")) 125 else 115,
        color = color, women = women, national = national)

private fun rug(id: String, name: String, short: String, words: List<String>, regions: Set<String> = emptySet(), color: Long = 0xFF1B4332, women: Boolean = false, national: Boolean = false) =
    League("rugby/$id", Sport.RUGBY, name, short, "rugby/$id", guideWords = words, regions = regions, minutes = 110, color = color, women = women, national = national)
