package com.example.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "DepartmentAiAnalyzer"

data class DepartmentSampleCase(
    val label: String,
    val content: String
)

enum class DepartmentWorkflowType(
    val departmentId: String,
    val title: String,
    val taskDescription: String,
    val badgeLabel: String,
    val modelId: String,
    val modelTierLabel: String,
    val linkedAiRoleName: String,
    val knowledgeBaseTitle: String,
    val knowledgeBaseRules: String,
    val inputPlaceholder: String,
    val sampleCases: List<DepartmentSampleCase>
) {
    IT_SUPPORT(
        departmentId = "it_support",
        title = "IT-ondersteuning",
        taskDescription = "Inkomende helpdesktickets classificeren en vervolgstappen voorstellen.",
        badgeLabel = "Ticket Triage",
        modelId = "gemini-3.5-flash-lite",
        modelTierLabel = "Gemini 3.5 Flash-Lite",
        linkedAiRoleName = "IT_SUPPORT_AGENT",
        knowledgeBaseTitle = "IT Helpdesk Categorieën & SLA-matrix",
        knowledgeBaseRules = """
            Categorieën: (1) Netwerk & VPN, (2) Toegang, SSO & MFA, (3) Hardware & POS-terminals, (4) SaaS/ERP-applicaties, (5) Beveiligingsincident / Phishing.
            Prioriteit & SLA:
            - P1 Kritiek (reactie <15 min): kassa/POS down, bedrijfsbrede netwerkstoring of vermoedelijk datalek -> Direct escaleren naar L2/Security + incidentkanaal openen.
            - P2 Hoog (reactie <1 uur): geblokkeerd medewerkeraccount, VPN uitval voor team -> L1 reset / L2 Netwerk.
            - P3 Normaal (reactie <4 uur): softwarelicentie, printerstoring, trage laptop -> L1 instructie & herstartplan.
            - P4 Laag (reactie <24 uur): nieuwe monitor, algemene how-to vraag -> Standaard aanvraagformulier.
        """.trimIndent(),
        inputPlaceholder = "Plak een inkomend helpdeskticket (bijv. foutmelding, gebruiker, impact)...",
        sampleCases = listOf(
            DepartmentSampleCase(
                label = "POS-kassa offline",
                content = "Ticket #4821: De drie Stripe POS-terminals in filiaal Utrecht kunnen sinds 09:05 geen verbinding meer maken met wifi/4G. Klanten staan in de rij en betalingen timen out met foutcode NET_TIMEOUT."
            ),
            DepartmentSampleCase(
                label = "Verdachte e-mail (Phishing)",
                content = "Ticket #4825: Medewerker Laura heeft geklikt op een factuurlink van 'micros0ft-support.com' en haar wachtwoord ingevuld op een onbekende pagina. Nu komen er onbekende MFA-verzoeken binnen."
            ),
            DepartmentSampleCase(
                label = "SSO / VPN toegang",
                content = "Ticket #4830: Nieuwe accountmanager krijgt na wachtwoordwijziging foutmelding AADSTS50076 bij inloggen op de bedrijfs-VPN vanuit huis."
            )
        )
    ),
    HR_ONBOARDING(
        departmentId = "hr_onboarding",
        title = "HR",
        taskDescription = "Beantwoord vragen over de onboarding met behulp van het personeelshandboek.",
        badgeLabel = "Handboek Q&A",
        modelId = "gemini-3.8-flash",
        modelTierLabel = "Gemini 3.8 Flash",
        linkedAiRoleName = "HR_ONBOARDING_SPECIALIST",
        knowledgeBaseTitle = "Personeelshandboek — Onboarding (Hoofdstuk 1 t/m 5)",
        knowledgeBaseRules = """
            - Hoofdstuk 1 (Eerste Werkdag): Melden om 09:00 bij receptie met geldig legitimatiebewijs (paspoort/ID-kaart). Buddy-introductie en kantoorrondleiding op dag 1.
            - Hoofdstuk 2 (IT & Middelen): Zakelijke laptop, toegangsbadge en Microsoft/Google Workspace SSO liggen klaar bij IT-balie; hardware-aanvraag voor thuiswerkplek (monitor/stoel) vergoeding tot €750 na proeftijd van 1 maand.
            - Hoofdstuk 3 (Arbeidsvoorwaarden & Verlof): 25 vakantiedagen bij fulltime (40u), opbouw naar rato. Vakantie aanvragen via HR-portaal uiterlijk 2 weken vooraf. Ziek melden voor 09:00 bij direct leidinggevende én HR.
            - Hoofdstuk 4 (Vergoedingen): Reiskosten OV 100% vergoed (2e klas NS Business Card) of €0,23/km; thuiswerkvergoeding €2,35 per thuiswerkdag via maandelijkse declaratie vóór de 20e.
            - Hoofdstuk 5 (Verplichte Trainingen): AVG/Privacy e-learning en Veilig Werken-certificering verplicht afronden binnen 14 kalenderdagen na startdatum.
        """.trimIndent(),
        inputPlaceholder = "Stel een vraag van een nieuwe medewerker over onboarding of het personeelshandboek...",
        sampleCases = listOf(
            DepartmentSampleCase(
                label = "Thuiswerkvergoeding & spullen",
                content = "Ik begin maandag in het marketingteam en ga 2 dagen per week thuiswerken. Wanneer kan ik een monitor bestellen en hoe werkt de thuiswerk- en reiskostenvergoeding?"
            ),
            DepartmentSampleCase(
                label = "Eerste dag & verplichte training",
                content = "Wat moet ik meenemen op mijn eerste werkdag en welke online cursussen moet ik verplicht afronden in de eerste twee weken?"
            ),
            DepartmentSampleCase(
                label = "Verlof tijdens proeftijd",
                content = "Ik heb over drie weken een lang weekend gepland staan. Hoeveel vakantiedagen heb ik bij een 36-urige werkweek en hoe dien ik verlof of ziekte in?"
            )
        )
    ),
    FINANCE_PURCHASING(
        departmentId = "finance_purchasing",
        title = "Financiën",
        taskDescription = "Beoordeel aankoopaanvragen aan de hand van de goedkeuringsregels.",
        badgeLabel = "Goedkeuring",
        modelId = "gemini-4-argon",
        modelTierLabel = "Gemini 4 Argon",
        linkedAiRoleName = "FINANCE_APPROVAL_REVIEWER",
        knowledgeBaseTitle = "Financiële Goedkeuringsregels & Mandaatmatrix",
        knowledgeBaseRules = """
            Mandaatgrenzen (bedragen excl. BTW):
            - Niveau 1 (≤ €500): Teamlead keurt goed. 1 offerte of webshopbon + kostenplaats vereist.
            - Niveau 2 (€500,01 – €2.500): Afdelingsmanager keurt goed. Kostenplaats, budgetcheck en schriftelijke motivatie verplicht.
            - Niveau 3 (€2.500,01 – €15.000): Finance Controller keurt goed. Minimaal 2 vergelijkbare offertes + kostenplaats verplicht.
            - Niveau 4 (> €15.000): CFO + Inkoopcommissie. Minimaal 3 offertes, ROI-onderbouwing en getekend contractadvies verplicht.
            Aanvullende regels:
            - Elke nieuwe SaaS- of clouddienst vereist voorafgaand akkoord van IT-Security & Juridisch (DPA/AVG) ongeacht bedrag.
            - Budgetoverschrijding van >10% op kwartaalbudget wordt automatisch geblokkeerd voor herallocatie.
            - Splitsen van facturen om onder een mandaatgrens te blijven is streng verboden.
        """.trimIndent(),
        inputPlaceholder = "Voer de aankoopaanvraag in (artikel/dienst, bedrag excl. BTW, offertes, kostenplaats)...",
        sampleCases = listOf(
            DepartmentSampleCase(
                label = "Nieuwe SaaS-tool €4.200",
                content = "Aanvraag door Verkoop (kostenplaats KP-304): Jaarlicentie voor een nieuw AI-CRM analyseplatform t.w.v. €4.200 excl. BTW. Er is 1 offerte bijgevoegd van een Amerikaanse leverancier. Geen security-beoordeling aanwezig."
            ),
            DepartmentSampleCase(
                label = "Kantoorstoelen €1.450",
                content = "Aanvraag Faciliteiten (kostenplaats KP-110): 5 ergonomische bureaustoelen à €290 excl. BTW (totaal €1.450). Kostenplaatsbudget nog toereikend (€3.000 open), motivatie en 1 offerte toegevoegd, manager heeft per mail akkoord gegeven."
            ),
            DepartmentSampleCase(
                label = "Servercluster uitbreiding €22.000",
                content = "Aanvraag IT-Infra (KP-201): Uitbreiding cloud & on-prem back-up cluster voor €22.000 excl. BTW. Slechts 2 offertes toegevoegd; ROI-berekening ontbreekt nog."
            )
        )
    ),
    SALES_QUOTES(
        departmentId = "sales_quotes",
        title = "Verkoop",
        taskDescription = "Help vertegenwoordigers bij het vinden van de juiste productinformatie of richtlijnen voor offertes.",
        badgeLabel = "Offertes & Product",
        modelId = "gemini-3.8-flash",
        modelTierLabel = "Gemini 3.8 Flash",
        linkedAiRoleName = "SALES_ENABLEMENT_ADVISOR",
        knowledgeBaseTitle = "Productcatalogus & Offerterichtlijnen",
        knowledgeBaseRules = """
            Productpakketten:
            - GlobalMarket Starter (€149/mnd): Max 3 valuta's, standaard Stripe-koppeling, 2 POS-gebruikers, e-mailsupport (8x5).
            - GlobalMarket Pro Enterprise (€499/mnd): 135+ valuta's met live FX-omrekening, SEPA & internationale betaalrails, onbeperkt gebruikers, Room + Cloud sync, 24/7 SLA.
            - FitTrack POS Terminal (€349 eenmalig of €19/mnd lease): NFC/EMV + QR SKU-scanner + biometrische beveiliging.
            Offerterichtlijnen & Kortingen:
            - Standaard looptijd: 12 maanden, facturatie per jaar of kwartaal. Offertegeldigheid: max 30 dagen.
            - Korting 0% t/m 10%: Sales Representative mag zelfstandig aanbieden.
            - Korting 11% t/m 20%: Vereist goedkeuring Sales Manager + minimale contractduur 24 maanden.
            - Korting > 20%: Uitzondering via VP Sales + Finance, betalingstermijn Net-14 en vooruitbetaling per jaar verplicht.
        """.trimIndent(),
        inputPlaceholder = "Beschrijf de klantwens, gewenst pakket, aantal gebruikers of kortingsvraag...",
        sampleCases = listOf(
            DepartmentSampleCase(
                label = "Retailketen met 18% korting",
                content = "Een Europese sportketen wil 8 FitTrack POS-terminals en GlobalMarket Pro Enterprise voor 12 winkels afnemen. Ze vragen 18% korting en een betalingstermijn van 60 dagen. Wat mag ik offreren?"
            ),
            DepartmentSampleCase(
                label = "Startende webshop in NL/BE",
                content = "Kleine boetiek wil starten in Nederland en België met iDEAL en Bancontact, 1 kassa en max €200/maand budget. Welk pakket en hardware past het beste?"
            ),
            DepartmentSampleCase(
                label = "Enterprise 25% jaardeal",
                content = "Klant wil overstappen naar Pro Enterprise met 25% korting bij een 12-maands contract. Welke voorwaarden en goedkeuringen gelden volgens het offertebeleid?"
            )
        )
    ),
    CUSTOMER_SERVICE(
        departmentId = "customer_service",
        title = "Klantenservice",
        taskDescription = "Klachten sorteren op urgentie en onderwerp.",
        badgeLabel = "Klachtentriage",
        modelId = "gemini-3.5-flash-lite",
        modelTierLabel = "Gemini 3.5 Flash-Lite",
        linkedAiRoleName = "CUSTOMER_SERVICE_TRIAGE",
        knowledgeBaseTitle = "Klachtenmatrix: Urgentie & Onderwerproutering",
        knowledgeBaseRules = """
            Urgentieniveaus:
            - Kritiek (P1 - <1 uur reactie): Dubbele afschrijving / onterechte incasso, datalek, volledige uitval van bestelling/kassa, dreiging met toezichthouder/juridische stappen.
            - Hoog (P2 - <4 uur): Beschadigde levering bij grote zakelijke klant, herhaalde klacht (>2 contactmomenten), contractopzegging door ontevredenheid.
            - Normaal (P3 - <24 uur): Vertraagde zending (1-2 dagen), onduidelijke factuur, defect accessoire binnen garantie.
            - Laag (P4 - <72 uur): Algemene suggestie, UI-feedback, kleine schoonheidsfout zonder impact.
            Onderwerpen (Teams): Facturatie & Restitutie | Logistiek & Bezorging | Techniek & App | Contract & Privacy.
        """.trimIndent(),
        inputPlaceholder = "Plak het klantbericht of klachtdossier om urgentie, onderwerp en reactie te bepalen...",
        sampleCases = listOf(
            DepartmentSampleCase(
                label = "Dubbele afschrijving + jurist",
                content = "Beste klantenservice, er is zojuist twee keer €1.240 afgeschreven voor factuur #99182! Ik heb hier vorige week al over gebeld. Als dit niet vandaag wordt teruggestort schakel ik mijn rechtsbijstand en de Autoriteit Consument & Markt in."
            ),
            DepartmentSampleCase(
                label = "Vertraagd pakket",
                content = "Mijn bestelling zou gisteren geleverd worden maar de track & trace staat nog op 'gesorteerd'. Kunnen jullie kijken wanneer het aankomt?"
            ),
            DepartmentSampleCase(
                label = "Kapotte QR-scanner bij aflevering",
                content = "We hebben vandaag 4 scanners ontvangen voor onze winkelopening morgenochtend, maar één apparaat gaat helemaal niet aan."
            )
        )
    ),
    OPERATIONAL_CONTROL(
        departmentId = "operational_control",
        title = "Operationele controle",
        taskDescription = "Controleer of een ingediende aanvraag alle vereiste informatie bevat.",
        badgeLabel = "Compleetheidscheck",
        modelId = "gemini-3.8-flash",
        modelTierLabel = "Gemini 3.8 Flash",
        linkedAiRoleName = "OPERATIONAL_CONTROL_AUDITOR",
        knowledgeBaseTitle = "Operationele Aanvraag Checklist (7 Verplichte Velden)",
        knowledgeBaseRules = """
            Elke operationele aanvraag moet ALLE 7 verplichte onderdelen bevatten voordat behandeling start:
            1. Aanvrager & Afdeling (naam, e-mail, team)
            2. Kostenplaats of Projectcode (formaat KP-xxx of PRJ-xxxx)
            3. Duidelijk doel & operationele scope (wat verandert er en waarom)
            4. Begroting / Financiële impact (bedrag excl. BTW en dekking)
            5. Gewenste start- en opleverdatum
            6. Risico- & continuïteitsanalyse (impact op bestaande processen/klanten)
            7. Akkoord / handtekening afdelingshoofd
            Beoordeling: Markeer als 'Compleet' alleen als alle 7 velden concreet zijn ingevuld; anders 'Onvolledig' met exacte lijst ontbrekende velden.
        """.trimIndent(),
        inputPlaceholder = "Plak een ingediende operationele aanvraag om op volledigheid te controleren...",
        sampleCases = listOf(
            DepartmentSampleCase(
                label = "Onvolledig verzoek (velden missen)",
                content = "Aanvraag door Mark de Vries (Logistiek): We willen volgende maand een extra scannerlijn inrichten in magazijn B om sneller pakketten te verwerken. Budget is ongeveer €3.500. Graag zo snel mogelijk oppakken!"
            ),
            DepartmentSampleCase(
                label = "Volledige aanvraag",
                content = "Aanvrager: Sophie Bakker (Operatie, s.bakker@bedrijf.nl). Kostenplaats: KP-402. Scope: Vervangen van 2 oude labelprinters door thermische Zebra-printers om stilstand bij piekuren te voorkomen. Budget: €1.890 excl. BTW binnen Q4-onderhoudsbudget. Startdatum: 15 januari, oplevering 20 januari. Risico: Tijdelijke omschakeling van 30 min buiten piektijd; fallback via oude printer. Manager akkoord: Getekend door R. Jansen (Hoofd Operatie)."
            ),
            DepartmentSampleCase(
                label = "Risico & akkoord ontbreken",
                content = "Team Financiën (KP-105) wil automatische SEPA-batchverwerking aanzetten op 1 februari. Kosten €900 eenmalig, doel is snellere uitbetaling aan leveranciers."
            )
        )
    ),
    LEGAL_COMPLIANCE(
        departmentId = "legal_compliance",
        title = "Juridische aspecten of naleving",
        taskDescription = "Verwijs gebruikers naar het juiste beleid of de juiste checklist.",
        badgeLabel = "Beleid & Checklist",
        modelId = "gemini-4-argon",
        modelTierLabel = "Gemini 4 Argon",
        linkedAiRoleName = "LEGAL_COMPLIANCE_GUIDE",
        knowledgeBaseTitle = "Juridisch Beleidsregister & Nalevingschecklists",
        knowledgeBaseRules = """
            Beleid & Checklists:
            - POL-01 AVG / Privacybeleid & DPIA-checklist: Vereist bij nieuwe verwerking van persoonsgegevens, externe SaaS met klantdata, of doorgifte buiten EER (DPA + Standard Contractual Clauses).
            - POL-02 PCI-DSS & Betaalbeveiliging Checklist: Verplicht bij elke aanpassing aan betaalpagina's, kaartdata, 3DS2 SCA of POS-terminals.
            - POL-03 Wwft / KYC & Sanctie-screening Checklist: Verplicht bij onboarding van nieuwe zakelijke handelspartners, hoge contante/crypto-transacties of risicolanden.
            - POL-04 Integriteit, Anti-corruptie & Geschenkenbeleid: Relatiegeschenken of etentjes > €50 altijd registreren in het compliance-register en vooraf melden bij Compliance Officer.
            - POL-05 Contractreview & NDA-checklist: Geheimhoudingsovereenkomst (NDA) vóór het delen van vertrouwelijke informatie; leverancierscontracten >€10.000 of >12 maanden altijd juridisch laten toetsen op aansprakelijkheid en opzegtermijn.
        """.trimIndent(),
        inputPlaceholder = "Beschrijf de situatie of juridische/compliancevraag voor beleidsverwijzing...",
        sampleCases = listOf(
            DepartmentSampleCase(
                label = "US marketingtool met klantmails",
                content = "Marketing wil volgende week klant-e-mailadressen en koopgeschiedenis koppelen aan een nieuwe AI-nieuwsbrieftool waarvan de servers in de Verenigde Staten staan. Welk beleid en welke checklist moeten we volgen?"
            ),
            DepartmentSampleCase(
                label = "Relatiegeschenk van leverancier",
                content = "Een betaalpartner nodigt twee van onze inkopers uit voor een VIP-diner en congres t.w.v. €350 per persoon tijdens het sluiten van een nieuw contract. Mag dit?"
            ),
            DepartmentSampleCase(
                label = "Nieuwe B2B-partner onboarden",
                content = "Een nieuwe wederverkoper uit Turkije wil via ons platform €80.000 per maand verwerken. Welke compliance-stappen en checklists zijn verplicht?"
            )
        )
    ),
    EDUCATION_TRAINING(
        departmentId = "education_training",
        title = "Onderwijs of training",
        taskDescription = "Adviseer leermiddelen op basis van de behoeften van de leerling.",
        badgeLabel = "Leerpad Advies",
        modelId = "gemini-3.8-flash",
        modelTierLabel = "Gemini 3.8 Flash",
        linkedAiRoleName = "EDUCATION_LEARNING_ADVISOR",
        knowledgeBaseTitle = "Catalogus Leermiddelen & Adaptieve Leerroutes",
        knowledgeBaseRules = """
            Beschikbare Leermiddelen:
            - Basis Rekenen & Visuele Wiskunde (interactieve video's + oefenkaarten, visueel/stapsgewijs, tempo zelfstandig)
            - Taal & Zakelijk Schrijven NL/EN (korte micro-modules, audio-ondersteuning bij dyslexie, spreek/schrijf-feedback)
            - Data, Spreadsheets & Dashboards (praktijkopdrachten met echte verkoopdatasets, niveau Beginner -> Gevorderd)
            - Programmeren & AI-geletterdheid (interactieve sandbox + korte quizzen na elke 15 min)
            - Klantcommunicatie & Soft Skills (rollenspel-scenario's, video-voorbeelden, reflectiekaarten)
            Didactische matching: Stem werkvorm (visueel, auditief, praktijk/hands-on), sessieduur (15 min microlearning vs 45 min verdieping) en toetsvorm af op niveau, leerdoel en eventuele leerondersteuning (zoals dyslexie of tijdsgebrek).
        """.trimIndent(),
        inputPlaceholder = "Beschrijf het leerdoel, huidige niveau, leerstijl en eventuele behoeften van de leerling...",
        sampleCases = listOf(
            DepartmentSampleCase(
                label = "Leerling met dyslexie & tijdsgebrek",
                content = "Deelnemer (niveau MBO-3) wil in 6 weken beter zakelijke e-mails leren schrijven en basiskennis Excel opdoen. Heeft dyslexie, leert het best via korte video's en audio, en heeft maar 20 minuten per dag."
            ),
            DepartmentSampleCase(
                label = "Overstap naar Data-analist",
                content = "Medewerker met sterke rekenskills maar zonder programmeerervaring wil binnen 3 maanden dashboards kunnen bouwen en AI-tools leren gebruiken op werkdata."
            ),
            DepartmentSampleCase(
                label = "Nieuwe baliemedewerker",
                content = "Leerling vindt lange teksten saai maar leert snel in de praktijk. Doel: zelfverzekerd moeilijke klantgesprekken voeren."
            )
        )
    ),
    MARKETING_CAMPAIGNS(
        departmentId = "marketing_campaigns",
        title = "Marketing",
        taskDescription = "Beoordeel campagneaanvragen en stel de benodigde materialen voor.",
        badgeLabel = "Campagne Review",
        modelId = "gemini-3.8-flash",
        modelTierLabel = "Gemini 3.8 Flash",
        linkedAiRoleName = "MARKETING_CAMPAIGN_REVIEWER",
        knowledgeBaseTitle = "Campagnerichtlijnen & Benodigde Materialenmatrix",
        knowledgeBaseRules = """
            Beoordelingscriteria Campagneaanvraag:
            1. Doelgroep & B2B/B2C-segment scherp gedefinieerd
            2. Meetbare KPI (leads, MQL's, omzet, CTR of merkherkenning)
            3. Budget & kanaalkeuze passend bij doelgroep
            4. Doorlooptijd: min. 10 werkdagen voor digitale campagnes, min. 20 werkdagen voor drukwerk/events.
            Materialen per kanaal:
            - Social Ads (LinkedIn/Instagram/Meta): 3 beeldformaten (1080x1080, 1080x1920, 1200x628), korte video (15s), 2 copy-varianten.
            - E-mail & CRM: Responsive template, A/B-onderwerpregels, CTA-knop + AVG opt-out link.
            - Web & Conversie: Dedicate landingspagina, UTM-parameters, leadformulier, product-one-pager PDF.
            - Retail/Event: Roll-up banner, A4 POS-toonbankkaart met QR-code, partner-persbericht.
        """.trimIndent(),
        inputPlaceholder = "Beschrijf de campagneaanvraag (doel, doelgroep, kanalen, timing, budget)...",
        sampleCases = listOf(
            DepartmentSampleCase(
                label = "Q1 B2B-lancering Betaalterminal",
                content = "Aanvraag Product Marketing: We willen volgende maand onze nieuwe FitTrack POS-terminal lanceren voor MKB-retailers in Nederland en Duitsland via LinkedIn, e-mail en een webinar. Budget €8.500, start over 3 weken."
            ),
            DepartmentSampleCase(
                label = "Last-minute winkelactie (4 dagen)",
                content = "Sales vraagt vandaag om een volledige kortingsactie met gedrukte posters en Instagram-ads voor alle winkels die al over 4 werkdagen moet live gaan. Budget is nog niet bevestigd."
            ),
            DepartmentSampleCase(
                label = "Partner Co-Marketing Campagne",
                content = "Gezamenlijke voorjaarscampagne met 5 top-partners gericht op duurzame webshops. Doel: 150 demo-aanvragen in 6 weken, budget €5.000."
            )
        )
    ),
    FACILITIES_MAINTENANCE(
        departmentId = "facilities_maintenance",
        title = "Faciliteiten",
        taskDescription = "Onderhoudsverzoeken prioriteren en beoordelen.",
        badgeLabel = "Onderhoud SLA",
        modelId = "gemini-3.5-flash-lite",
        modelTierLabel = "Gemini 3.5 Flash-Lite",
        linkedAiRoleName = "FACILITIES_TRIAGE_PLANNER",
        knowledgeBaseTitle = "Faciliteiten SLA & Prioriteringsregels",
        knowledgeBaseRules = """
            Prioritering Onderhoudsverzoeken:
            - P1 Nood / Veiligheid (<30 min): Waterlekkage bij elektra, gaslucht, defecte brandmeldinstallatie, stroomuitval, persoon vast in lift -> Direct storingsdienst bellen + gebouwzone afsluiten.
            - P2 Urgent / Bedrijfskritisch (<4 uur): Koeling serverruimte defect, toegangsdeur/slagboom sluit niet, hoofdverwarming uit bij vorst, verstopt hoofdtoilet -> Monteur zelfde dag.
            - P3 Normaal / Comfort (<48 uur): Knipperende LED-lamp, klemmende vergaderdeur, koffiemachine storing, kapotte bureaustoel -> Reguliere huismeesterronde.
            - P4 Gepland / Esthetisch (Week-/Maandplanning): Schilderwerk, extra plantenbak, bureauverhuizing, herinrichting -> Inplannen in onderhoudsvenster.
        """.trimIndent(),
        inputPlaceholder = "Voer het onderhoudsverzoek in (locatie, probleem, veiligheids- of werkimpact)...",
        sampleCases = listOf(
            DepartmentSampleCase(
                label = "Lekkage boven serverkast",
                content = "Melding 2e verdieping vleugel Noord: Er druppelt water uit het systeemplafond recht boven het patchpanel en de serverkast. De vloer wordt al nat."
            ),
            DepartmentSampleCase(
                label = "Koffiemachine & lamp defect",
                content = "Op de 4e verdieping geeft het koffieapparaat een ontkalkingsfout en knippert één tl-buis in vergaderkamer 'Damrak'."
            ),
            DepartmentSampleCase(
                label = "Toegangsdeur garage sluit niet",
                content = "De automatische roldeur van de parkeergarage blijft open staan en reageert niet meer op toegangspassen. Het pand gaat om 19:00 dicht."
            )
        )
    ),
    INSURANCE_CLAIMS(
        departmentId = "insurance_claims",
        title = "Verzekeringen of schadeclaims",
        taskDescription = "Een dossier beoordelen en prioriteit of actie aanbevelen.",
        badgeLabel = "Dossier & Claim",
        modelId = "gemini-4-argon",
        modelTierLabel = "Gemini 4 Argon",
        linkedAiRoleName = "INSURANCE_CLAIMS_ASSESSOR",
        knowledgeBaseTitle = "Schadebeoordelingsrubriek & Dossiercontrole",
        knowledgeBaseRules = """
            Beoordelingsstappen Schadedossier:
            1. Polis & Dekkingscheck: Polisnummer actief, schadedatum binnen looptijd, uitsluitingen & eigen risico (€250 standaard / €1.000 zakelijk) toetsen.
            2. Vereiste Bewijsstukken: Schadeformulier, datum/tijd/oorzaak, foto's van schade, aankoopfactuur of taxatie, en proces-verbaal/politieaangifte bij diefstal of vandalisme.
            3. Prioritering & Actie:
               - Kritiek / Spoed: Letselschade, onbewoonbaarheid, bedrijfsschade > €10.000 -> Directe schade-expert aanwijzen + voorschot beoordelen binnen 24u.
               - Compleet Standaarddossier (≤ €2.500): Directe uitbetalingsgoedkeuring minus eigen risico.
               - Onvolledig Dossier: Dossier op 'In afwachting van stukken' en gericht bewijs opvragen.
               - Risico-indicatoren (tegenstrijdige data, ontbrekend politierapport bij diefstal, onverklaarbare waarde): Doorverwijzen naar Speciale Zaken / verificatie.
        """.trimIndent(),
        inputPlaceholder = "Plak de samenvatting van het schadedossier (polis, schadebedrag, bewijsstukken)...",
        sampleCases = listOf(
            DepartmentSampleCase(
                label = "Inbraakschade winkel €14.500",
                content = "Dossier #CLM-7741 (Bedrijfspolis Zakelijk Pro, eigen risico €1.000): Gisteravond ingebroken bij winkelpand; ruit ingeslagen en 8 laptops/POS-terminals gestolen. Geschatte schade €14.500 + omzetverlies. Politie-aangifte, camerabeelden en voorraadfacturen bijgevoegd."
            ),
            DepartmentSampleCase(
                label = "Waterschade zonder bewijs",
                content = "Dossier #CLM-7752: Verzekerde claimt €3.200 schade aan parketvloer door lekkende wasmachine op 12 november. Er zijn nog geen foto's, geen reparatieofferte van loodgieter en de polis is pas op 10 november afgesloten."
            ),
            DepartmentSampleCase(
                label = "Kleine ruitschade €480",
                content = "Dossier #CLM-7760 (Eigen risico €150): Steenslag voorruit bedrijfsbus. Factuur van autoglashersteller (€480) en foto's volledig aanwezig; polis actief sinds 2023."
            )
        )
    ),
    PROJECT_MANAGEMENT(
        departmentId = "project_management",
        title = "Projectmanagement",
        taskDescription = "Vat de projectaanvraagformulieren samen en markeer ontbrekende gegevens.",
        badgeLabel = "Project Charter",
        modelId = "gemini-3.8-flash",
        modelTierLabel = "Gemini 3.8 Flash",
        linkedAiRoleName = "PROJECT_INTAKE_MANAGER",
        knowledgeBaseTitle = "Projectaanvraagformulier (Verplichte Project Charter Velden)",
        knowledgeBaseRules = """
            Een volledig projectaanvraagformulier bevat:
            1. Projecttitel & Opdrachtgever (Sponsor)
            2. Business Case & Doelstelling (meetbare waarde / ROI)
            3. Scope & Deliverables (wat hoort er wél en níet bij)
            4. Tijdlijn & Mijlpalen (startdatum, go-live, fasering)
            5. Budget & Benodigde Capaciteit (EUR-raming + uren/FTE per team)
            6. Risico's & Afhankelijkheden (technisch, juridisch, leveranciers)
            7. Acceptatiecriteria / KPI's voor succes
            Opdracht: Vat het formulier beknopt samen en markeer elk ontbrekend of te vaag ingevuld onderdeel.
        """.trimIndent(),
        inputPlaceholder = "Plak het ingediende projectaanvraagformulier om samen te vatten en ontbrekende gegevens te markeren...",
        sampleCases = listOf(
            DepartmentSampleCase(
                label = "ERP-migratie (deels ingevuld)",
                content = "Projectaanvraag: 'Overstap naar Cloud Facturatie 2026'. Opdrachtgever: Afdeling Finance. Doel: Handmatig factureren terugbrengen en sneller afsluiten per maand. Deliverables: Nieuwe facturatiemodule koppelen met Stripe en bankkoppeling. Gewenste livegang: Q2 2026. Capaciteit en budget moeten nog met IT worden afgestemd. Risico's niet ingevuld."
            ),
            DepartmentSampleCase(
                label = "Klantportaal v2 (compleet)",
                content = "Project: Klantportaal 2.0. Sponsor: COO Erik Visser. Business Case: €120k besparing op supporttickets (-35%) binnen 12 maanden. Scope: Self-service facturen, FitTrack abonnement wijzigen en SSO; exclusief mobiele app. Mijlpalen: Design 1 feb, Bouw 1 mrt, Go-live 1 mei. Budget: €48.000 + 2 FTE dev/design. Risico's: Stripe webhook-limieten en AVG-audit; mitigeren via sandbox-loadtest. KPI: >70% adoptie binnen 60 dagen."
            ),
            DepartmentSampleCase(
                label = "Vaag AI-initiatief",
                content = "Titel: AI Chatbot voor alles. Indiener: Sales. We willen heel graag een chatbot op de site zodat klanten sneller antwoord krijgen. Graag volgende maand live. Verder nog geen details."
            )
        )
    );

    val systemInstruction: String
        get() = """
            Je bent de gespecialiseerde AI-assistent voor de afdeling '$title' binnen GlobalMarket Pro.
            Jouw kerntaak: $taskDescription
            Antwoord altijd in helder, zakelijk Nederlands en baseer je beoordeling strikt op onderstaande bedrijfsregels/kennisbank en de door de gebruiker aangeleverde casus.
            Verzin geen verzonnen goedkeuringen als vereiste informatie ontbreekt — markeer ontbrekende gegevens expliciet.

            [$knowledgeBaseTitle]
            $knowledgeBaseRules
        """.trimIndent()
}

data class DepartmentAssessmentResult(
    val departmentId: String,
    val departmentTitle: String,
    val categorie: String,
    val prioriteitOfUrgentie: String,
    val statusBeoordeling: String,
    val samenvatting: String,
    val ontbrekendeGegevens: List<String>,
    val aanbevolenActies: List<String>,
    val beleidsReferentie: String,
    val rawInput: String,
    val modelUsed: String,
    val timestampMs: Long = System.currentTimeMillis()
)

sealed interface DepartmentAnalysisUiState {
    data object Idle : DepartmentAnalysisUiState
    data object Loading : DepartmentAnalysisUiState
    data class Success(val result: DepartmentAssessmentResult) : DepartmentAnalysisUiState
    data class Error(val message: String) : DepartmentAnalysisUiState
}

interface DepartmentAiAnalyzer {
    suspend fun analyze(
        department: DepartmentWorkflowType,
        userInput: String
    ): DepartmentAssessmentResult
}

class FirebaseDepartmentAiAnalyzer : DepartmentAiAnalyzer {

    private val assessmentSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "categorie" to Schema.string(
                    description = "Classificatie, onderwerp, tickettype of dossiercategorie in het Nederlands"
                ),
                "prioriteitOfUrgentie" to Schema.string(
                    description = "Prioriteitsniveau, urgentie of mandaatniveau (bijv. P1 Kritiek, Hoog, Normaal, Niveau 3 Controller)"
                ),
                "statusBeoordeling" to Schema.string(
                    description = "Korte statusconclusie (bijv. Compleet, Onvolledig, Goedkeuring vereist, Escalatie vereist, Directe actie)"
                ),
                "samenvatting" to Schema.string(
                    description = "Beknopte inhoudelijke samenvatting en beoordeling in helder Nederlands (2-4 zinnen)"
                ),
                "ontbrekendeGegevens" to Schema.array(
                    items = Schema.string(),
                    description = "Lijst met ontbrekende velden, bewijsstukken of openstaande voorwaarden; leeg als alles compleet is"
                ),
                "aanbevolenActies" to Schema.array(
                    items = Schema.string(),
                    description = "Concrete vervolgstappen, benodigde materialen, leermiddelen of adviezen op volgorde"
                ),
                "beleidsReferentie" to Schema.string(
                    description = "Specifiek geraadpleegd hoofdstuk, goedkeuringsregel, SLA, checklist of beleidsdocument"
                )
            )
        )
    }

    private val modelCache = ConcurrentHashMap<String, GenerativeModel>()

    private fun modelFor(department: DepartmentWorkflowType): GenerativeModel {
        val key = "${department.departmentId}:${department.modelId}"
        return modelCache.getOrPut(key) {
            Firebase.ai.generativeModel(
                modelName = department.modelId,
                generationConfig = generationConfig {
                    responseMimeType = "application/json"
                    responseSchema = assessmentSchema
                },
                systemInstruction = content {
                    text(department.systemInstruction)
                }
            )
        }
    }

    override suspend fun analyze(
        department: DepartmentWorkflowType,
        userInput: String
    ): DepartmentAssessmentResult {
        val cleanedInput = userInput.trim()
        require(cleanedInput.isNotEmpty()) { "Voer eerst een aanvraag, ticket of vraag in." }

        val prompt = buildString {
            appendLine("Afdeling: ${department.title}")
            appendLine("Opdracht: ${department.taskDescription}")
            appendLine()
            appendLine("Inkomende casus / invoer van gebruiker:")
            appendLine(cleanedInput)
            appendLine()
            appendLine("Lever de gestructureerde JSON-beoordeling in het Nederlands conform het schema.")
        }

        val response = try {
            withTimeout(60_000L) {
                modelFor(department).generateContent(prompt)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Department AI analysis timed out for ${department.departmentId}", e)
            throw e
        } catch (e: CancellationException) {
            throw e
        }

        val jsonText = response.text?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Gemini AI Logic gaf een leeg antwoord terug.")

        return parseAssessmentJson(
            jsonText = jsonText,
            department = department,
            rawInput = cleanedInput
        )
    }

    companion object {
        fun parseAssessmentJson(
            jsonText: String,
            department: DepartmentWorkflowType,
            rawInput: String
        ): DepartmentAssessmentResult {
            val json = JSONObject(jsonText)
            val missingArr = json.optJSONArray("ontbrekendeGegevens")
            val missing = buildList {
                if (missingArr != null) {
                    for (i in 0 until missingArr.length()) {
                        val item = missingArr.optString(i).trim()
                        if (item.isNotEmpty()) add(item)
                    }
                }
            }
            val actionsArr = json.optJSONArray("aanbevolenActies")
            val actions = buildList {
                if (actionsArr != null) {
                    for (i in 0 until actionsArr.length()) {
                        val item = actionsArr.optString(i).trim()
                        if (item.isNotEmpty()) add(item)
                    }
                }
            }
            return DepartmentAssessmentResult(
                departmentId = department.departmentId,
                departmentTitle = department.title,
                categorie = json.optString("categorie", department.badgeLabel).ifBlank { department.badgeLabel },
                prioriteitOfUrgentie = json.optString("prioriteitOfUrgentie", "Normaal").ifBlank { "Normaal" },
                statusBeoordeling = json.optString("statusBeoordeling", "Beoordeeld").ifBlank { "Beoordeeld" },
                samenvatting = json.optString("samenvatting", "").ifBlank { "Geen samenvatting ontvangen." },
                ontbrekendeGegevens = missing,
                aanbevolenActies = actions,
                beleidsReferentie = json.optString("beleidsReferentie", department.knowledgeBaseTitle)
                    .ifBlank { department.knowledgeBaseTitle },
                rawInput = rawInput,
                modelUsed = department.modelId
            )
        }
    }
}
