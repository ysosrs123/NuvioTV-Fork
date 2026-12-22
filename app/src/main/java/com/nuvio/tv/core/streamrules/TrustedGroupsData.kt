package com.nuvio.tv.core.streamrules

/**
 * Release group tiers for "Trusted release groups". The quality, regional, anime and low-quality lists are
 * extracted from the TRaSH Guides custom formats for Radarr (github.com/TRaSH-Guides/Guides,
 * docs/json/radarr/cf, commit f5fd613, 2026-12-13; MIT licensed, Copyright (c) 2021 TRaSH). Groups Arc
 * deliberately keeps out of the low-quality list follow TrashReleaseGroups.REMOVED_FROM_EXCLUDED.
 * GOOD_SMALL_FILES and FALLBACK_GROUPS are Arc's own ladders; the group names in them were chosen with the
 * Dictionarry database's efficiency tiers (github.com/Dictionarry-Hub/database) and the Dumpstarr database's
 * small-file and baseline lists (github.com/Dumpstarr/Database) as references.
 */
object TrustedGroupsData {
    const val SOURCE_VERSION = "trash-f5fd613"

    val TIERS: Map<TrustedList, List<List<String>>> = mapOf(
        TrustedList.REMUX to listOf(
            listOf(
                "3L", "ATELiER", "BiZKiT", "BLURANiUM", "BMF", "CiNEPHiLES", "FraMeSToR", "PiRAMiDHEAD", "PmP",
                "WiLDCAT", "ZQ"
            ),
            listOf(
                "NCmt", "playBD", "SiCFoI", "SURFINBIRD", "TEPES"
            ),
            listOf(
                "12GaugeShotgun", "decibeL", "EPSiLON", "HiFi", "iFT", "KRaLiMaRKo", "NTb", "PTP", "SumVision", "TOA",
                "TRiToN"
            )
        ),
        TrustedList.UHD_BLURAY to listOf(
            listOf(
                "ATELiER", "CtrlHD", "MainFrame", "DON", "W4NK3R"
            ),
            listOf(
                "HiDt", "HQMUX", "RandomBytes", "SoLaR"
            ),
            listOf(
                "BHDStudio", "hallowed", "HONE", "PTer", "SPHD", "WEBDV"
            )
        ),
        TrustedList.HD_BLURAY to listOf(
            listOf(
                "ATELiER", "BBQ", "BMF", "c0kE", "Chotab", "CRiSC", "CtrlHD", "D-Z0N3", "Dariush", "decibeL", "DON",
                "EbP", "EDPH", "Geek", "LolHD", "NCmt", "PTer", "TayTO", "TDD", "TnP", "VietHD", "ZQ", "ZoroSenpai"
            ),
            listOf(
                "EA", "HiDt", "HiSD", "iFT", "NTb", "QOQ", "SA89", "sbR", "SoLaR"
            ),
            listOf(
                "BHDStudio", "hallowed", "HiFi", "HONE", "LoRD", "playHD", "SPHD", "W4NK3R"
            )
        ),
        TrustedList.WEB to listOf(
            listOf(
                "ABBIE", "AJP69", "APEX", "BLUTONiUM", "BYNDR", "CMRG", "CRFW", "CRUD", "FLUX", "GNOME", "HONE", "KiNGS",
                "Kitsune", "MADSKY", "NOSiViD", "NTb", "NTG", "RAWR", "SiC", "TEPES", "TheFarm", "ZoroSenpai"
            ),
            listOf(
                "dB", "Flights", "MiU", "monkee", "MZABI", "PHOENiX", "playWEB", "SbR", "SMURF", "TOMMY", "XEBEC"
            ),
            listOf(
                "BLOOM", "Dooky", "FIEND", "GNOMiSSiON", "NINJACENTRAL", "NPMS", "ROCCaT", "SiGMA", "SLiGNOME",
                "SwAgLaNdEr"
            )
        ),
        TrustedList.ASIAN to listOf(
            listOf(
                "ANDY", "Archie", "ECLiPSE", "HBO", "HeavenlyOppa", "iTsOK", "JKCT", "LoveBug", "MARK", "MMR", "MrHulk",
                "Phanteam", "SH3LBY", "SYNFM", "Wendy"
            ),
            listOf(
                "PandaMoon"
            ),
            listOf(
                "ADWeb", "CHDWEB", "HDCTV", "HHWEB", "OurTV", "SHiNE"
            )
        ),
        TrustedList.ANIME_BLURAY to listOf(
            listOf(
                "DemiHuman", "FLE", "Flugel", "LYS1TH3A", "Moxie", "sam", "smol", "SoM"
            ),
            listOf(
                "Aergia", "Arg0", "Arid", "BlackRose", "FateSucks", "hydes", "hchcsen", "JOHNTiTOR", "JySzE", "koala",
                "Kulot", "LostYears", "Lulu", "Meakes", "Orphan", "Vodes", "WAP", "YURI", "ZeroBuild"
            ),
            listOf(
                "ARC", "BBT-RMX", "cappybara", "ChucksMux", "CRUCiBLE", "CUNNY", "Cunnysseur", "Doc", "fig",
                "Headpatter", "Inka-Subs", "LaCroiX", "Legion", "Mehul", "MTBB", "Mysteria", "NAN0", "nekotan", "Netaro",
                "Noiy", "npz", "NTRX", "Okay-Subs", "P9", "PMR", "RUDY", "RaiN", "RMX", "Sekkon", "Serendipity", "sgt",
                "SubsMix", "Sylvar", "uba", "ZR"
            ),
            listOf(
                "ABdex", "Afro", "aRMX", "BiRJU", "BKC", "CBT", "Chimera", "derp", "DIY", "EXP", "Foxtrot", "grimf",
                "IK", "Iznjie Biznjie", "Kaleido-subs", "Kametsu", "Kawatare", "KH", "LazyRemux", "Metal", "MK",
                "neko-kBaraka", "OZR", "Pizza", "pog42", "Quetzal", "Reza", "SCY", "Shimatta", "Smoke", "Spirale", "UDF",
                "UQW", "Virtuality", "Vanilla", "VULCAN"
            ),
            listOf(
                "Animorphs", "AOmundson", "ASC", "Baws", "Beatrice", "B00BA", "Cait-Sidhe", "CsS", "CTR", "D4C",
                "deanzel", "Drag", "eldon", "Freehold", "GHS", "Hark0N", "Holomux", "Judgement", "MC", "mottoj", "NH",
                "NTRM", "o7", "QM", "Thighs", "TTGA", "UltraRemux", "WBDP", "WSE", "Yuki"
            ),
            listOf(
                "ANE", "Bunny-Apocalypse", "CyC", "Datte13", "EJF", "GetItTwisted", "GSK_kun", "iKaos", "karios",
                "Pookie", "RASETSU", "Starbez", "Tsundere", "Yoghurt", "YURASUKA"
            ),
            listOf(
                "9volt", "AC", "Almighty", "Asakura", "Asenshi", "BlurayDesuYo", "Bolshevik", "Brrrrrrr", "Chihiro",
                "Commie", "Crow", "Dae", "Dekinai", "Dragon-Releases", "DragsterPS", "Exiled-Destiny", "FFF", "Final8",
                "Geonope", "GJM", "iAHD", "inid4c", "Koten_Gars", "kuchikirukia", "LCE", "NTW", "orz", "RAI", "REVO",
                "SCP-2223", "Senjou", "SEV", "THORA", "Vivid"
            ),
            listOf(
                "AkihitoSubs", "Arukoru", "EDGE", "EMBER", "GHOST", "Judas", "naiyas", "Nep_Blanc", "Prof"
            )
        ),
        TrustedList.ANIME_WEB to listOf(
            listOf(
                "Arg0", "Arid", "Baws", "FLE", "LostYears", "LYS1TH3A", "McBalls", "sam", "SCY", "Setsugen", "smol",
                "SoM", "Vodes", "Z4ST1N", "ZeroBuild"
            ),
            listOf(
                "0x539", "Asakura", "BlackRose", "Cyan", "Cytox", "Dae", "Foxtrot", "Gao", "GSK_kun", "Half-Baked",
                "HatSubs", "MALD", "MTBB", "Not-Vodes", "Okay-Subs", "Pizza", "Reza", "Slyfox", "SoLCE", "Tenshi"
            ),
            listOf(
                "AnoZu", "Dooky", "Kitsune", "SubsPlus+", "ZR"
            ),
            listOf(
                "Erai-Raws", "ToonsHub", "VARYG"
            ),
            listOf(
                "BlueLobster", "GST", "HorribleRips", "HorribleSubs", "KAN3D2M", "KiyoshiStar", "Lia", "NanDesuKa",
                "PlayWeb", "SobsPlease", "Some-Stuffs", "SubsPlease", "URANIME", "ZigZag"
            ),
            listOf(
                "9volt", "Asenshi", "Chihiro", "Commie", "DameDesuYo", "Doki", "GJM", "Kaleido", "Kantai", "KawaSubs",
                "Tsundere"
            )
        ),
        TrustedList.GERMAN_REMUX to listOf(
            listOf(
                "TvR", "pmHD", "NIMA4K", "QfG", "WeebPinn", "MAMA"
            ),
            listOf(
                "MULTiPLEX", "RHD", "HDSource", "iNCEPTION", "FX", "RocketHD"
            )
        ),
        TrustedList.GERMAN_BLURAY to listOf(
            listOf(
                "ZeroTwo", "TSCC", "TvR", "NIMA4K", "TVS", "PXL", "CNY", "WeebPinn", "MAMA",
                "WalterBishop"
            ),
            listOf(
                "VECTOR", "MULTiPLEX", "SiXTYNiNE", "Oergel", "ABJ", "paranoid06", "RocketHD", "toto"
            ),
            listOf(
                "RobertDeNiro", "LeetHD", "RHD", "HDSource", "UNFIrED", "iNCEPTION", "FX", "RDR"
            )
        ),
        TrustedList.GERMAN_WEB to listOf(
            listOf(
                "CNY", "D02KU", "KOMET", "MEDiATHEK", "NIMA4K", "pmHD", "PXL", "QfG", "RiiR", "SLiDE",
                "TSCC", "TvR", "TVS", "WalterBishop", "WeebPinn", "ZeroTwo"
            ),
            listOf(
                "4SF", "ABJ", "MULTiPLEX", "Oergel", "paranoid06", "SiXTYNiNE", "VECTOR", "toto"
            ),
            listOf(
                "RobertDeNiro", "BALENCiAGA", "HDSource", "FLORiX", "FX", "RDR"
            )
        ),
        TrustedList.FRENCH_REMUX to listOf(
            listOf(
                "BlackAngel", "Choco", "HDForever", "MAX", "ONLY", "Psaro", "Sicario", "Tezcat74", "TyrellCorp", "Zapax"
            ),
            listOf(
                "BDHD", "FtLi", "Goldenyann", "HeavyWeight", "KTM", "MARBLECAKE", "MUSTANG", "Obi", "PEPiTE", "QUEBEC63",
                "ROMKENT"
            )
        ),
        TrustedList.FRENCH_UHD_BLURAY to listOf(
            listOf(
                "FLOP", "FRATERNiTY", "FoX", "Psaro"
            ),
            listOf(
                "DUSTiN", "FCK", "FrIeNdS", "QUALiTY"
            )
        ),
        TrustedList.FRENCH_HD_BLURAY to listOf(
            listOf(
                "BDHD", "FoX", "FRATERNiTY", "FrIeNdS", "MAX", "Psaro", "YODA"
            ),
            listOf(
                "HDForever", "HeavyWeight", "MARBLECAKE", "MYSTERiON", "NoNE", "ONLY", "ONLYMOViE", "TkHD", "UTT"
            )
        ),
        TrustedList.FRENCH_WEB to listOf(
            listOf(
                "BONBON", "FCK", "FW", "FoX", "FRATERNiTY", "FrIeNdS", "MOONLY", "MTDK", "PATOPESTO", "Psaro", "RG",
                "SUPPLY", "TFA", "TiNA"
            ),
            listOf(
                "ALLDAYiN", "ARK01", "HeavyWeight", "NEO", "NoNe", "ONLYMOViE", "POTO", "Slay3R", "TkHD", "WaCkS"
            )
        )
    )

    /** Arc's own ladder of small, well made encodes, for Data saver, Low-power device and 1080p HD. */
    val GOOD_SMALL_FILES: List<List<String>> = listOf(
        listOf(
            "QxR", "Tigole", "TAoE", "afm72", "Bandi", "Bluespots", "Celdra", "FreetheFish", "Garshasp", "Ghost",
            "Ime", "Kappa", "Langbard", "LION", "Panda", "MONOLITH", "Natty", "r00t", "RCVR", "RZeroX", "SAMPA",
            "Silence", "t3nzin", "UTR", "YOGI"
        ),
        listOf(
            "DarQ", "LSt", "SQS", "Vialle", "NAN0", "iVy", "KONTRAST", "PHOCiS", "YAWNiX", "Vyndros", "edge2020"
        ),
        listOf(
            "PSA", "MeGusta", "ELiTE", "GalaxyRG", "LAMA", "YTS", "YTS.MX", "YIFY"
        )
    )

    /** Decent fallbacks: a small lift over unknown groups when no tiered copy exists. */
    val FALLBACK_GROUPS: List<String> = listOf(
        "DarQ", "DiscoD", "PiRaTeS", "SuccessfulCrab", "Vyndros", "Weasley", "edge2020"
    )

    /** Known for poor, mislabelled or dishonest copies: pushed down, or hidden when the viewer chooses so. */
    val LOW_QUALITY: List<String> = listOf(
        "126811", "24xHD", "41RGB", "4K4U", "AOC", "AROMA", "aXXo", "AZAZE", "BARC0DE", "BAUCKLEY", "BdC", "BTM",
        "C1NEM4", "C4K", "CDDHD", "CHAOS", "CiNE", "CLEANUP", "COLLECTiVE", "CREATiVE24", "CrEwSaDe", "CTFOH",
        "d3g", "DDR", "DNL", "DRX", "E", "EPiC", "FaNGDiNG0", "Feranki1980", "FGT", "FMD", "FRDS", "FS", "FZHD",
        "GHD", "GPTHD", "HDHUB4U", "HDS", "HDT", "HDTime", "HDWinG", "iNTENSO", "iPlanet", "jennaortega", "JFF",
        "KC", "KiNGDOM", "KIRA", "L0SERNIGHT", "Leffe", "Liber8", "LiGaS", "LUCY", "MarkII", "Mesc", "mHD",
        "mSD", "NhaNc3", "nHD", "nikt0", "NoGroup", "nSD", "OFT", "Pahe", "PATOMiEL", "PRODJi", "PTNK", "RARBG",
        "RBB", "RDN", "RiffTrax", "RU4HD", "SANTi", "Scene", "SHD", "ShieldBearer", "STUTTERSHIT", "SUNSCREEN",
        "SyncUP", "TBS", "TEKNO3D", "TIKO", "VISIONPLUSHDR", "WAF", "x0r", "Zeus", "1XBET", "BEN THE MEN",
        "D3US", "EVO", "HHWEB", "PiRaTeS", "R&H", "SWTYBLZ", "TeeWee", "UnKn0wn",
        "Will1869", "alfaHD", "BAT", "BlackBit", "BNd", "C.A.A", "C76", "Cory", "CYPHER", "EniaHD", "EXTREME",
        "FF", "FOXX", "G4RiS", "GUEIRA", "LCD", "MGE", "MLH", "N3G4N", "OldT", "ONLYMOViE", "PD", "PTHome",
        "RiPER", "RK", "SiGLA", "Tars", "TM", "tokar86a", "TURG", "TvR", "vnlls", "WTV", "XiQUEXiQUE",
        "Yatogam1", "YusukeFLA", "ZigZag", "ZNM", "AppleTor", "Luvmichelle", "MagicStar", "NEXT", "Taengoo",
        "unco", "unco@AvistaZ", "2dead", "AIDA", "AVTOMAT", "Cancer58", "EMVY", "FORMBA", "FRAGGERS", "FSX",
        "GETB8", "HELD", "iSSEYMiYAKE", "kala", "Kristallprinz", "LAW", "LizardSquad", "LuRCH", "MBA", "MEGA",
        "N2D2", "OJ", "omikron", "ORCA88", "P73", "PaZ", "Pendeti", "PiKACHU", "PL", "POE", "PS", "PsO", "REEL",
        "SD7", "SHOWE", "SHOWEHD", "SunDry", "TFARC", "TVARCHiV", "TVP", "Tylor.D", "UTOPiA", "VideoStar",
        "Whistler", "WOTT", "ZaidaNulled",
        "0neshot", "224", "A-Destiny", "AceAres", "AhmadDev", "Anime Chap", "Anime Land",
        "Anime Time", "AnimeDynastyEN", "AnimeKuro", "AnimeRG", "Animesubs", "AnimeTR", "Anitsu", "AniVoid",
        "ArataEnc", "AREY", "Ari", "ASW", "BJX", "BlackLuster", "bonkai77", "CameEsp", "Cat66", "CBB",
        "Cerberus", "Cleo", "CuaP", "DaddySubs", "DARKFLiX", "DB", "DBArabic", "Deadmau- RAWS", "DKB", "DP",
        "DsunS", "Emmid", "ExREN", "FAV", "Fish", "FunArts", "GERMini", "Hakata Ramen", "Hall_of_C", "Hatsuyuki",
        "HAV1T", "HENiL", "Hitoku", "HollowRoxas", "HR", "ICEBLUE", "iPUNISHER", "JacobSwaggedUp",
        "Johnny-englishsubs", "Kallango", "Kanjouteki", "KEKMASTERS", "Kirion", "KQRM", "KRP", "LoliHouse",
        "mal lu zen", "Man.K", "Maximus", "MD", "mdcx", "Metaljerk", "MGD", "MiniFreeza", "MiniMTBB",
        "MinisCuba", "MiniTheatre", "Mites", "Modders Bay", "Mr. Deadpool", "NemDiggers", "neoHEVC", "Nokou",
        "NoobSubs", "NS", "Nyanpasu", "OldCastle", "Pantsu", "Pao", "phazer11", "Pixel", "Plex Friendly",
        "PnPSubs", "Polarwindz", "Project-gxs", "PuyaSubs", "QaS", "QCE", "Rando235", "Ranger", "Rapta",
        "Raze", "Reaktor", "RightShiftBy2", "Rip Time", "SAD", "Salieri", "Samir755", "SanKyuu",
        "SEiN", "sekkusu&ok", "SHFS", "shincaps", "SLAX", "Sokudo", "SRW", "SSA", "StrayGods", "Suki Desu",
        "TeamTurquoize", "Tenrai Sensei", "TnF", "TOPKEK", "Trix", "U3-Web", "UNBIASED", "uP", "USD",
        "Valenciano", "VipapkStudios", "Wardevil", "WtF Anime", "xiao-av1", "Yabai_Desu_NeRandomRemux",
        "YakuboEncodes", "youshikibi", "YuiSubs", "Yun", "zza"
    )
}
