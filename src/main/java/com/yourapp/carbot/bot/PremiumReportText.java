package com.yourapp.carbot.bot;

enum PremiumReportText {
    DAY("Д", "Д", "D", "D"),
    ALL("всё время", "увесь час", "celé období", "all time"),
    DAYS(" дней", " днів", " dní", " days"),
    TRACKING("\nСбор событий с ", "\nЗбір даних з ", "\nSběr dat od ", "\nTracking since "),
    OPENS("\n\n👥 За период · пользователей\nОткрыли Premium — ", "\n\n👥 За період · користувачі\nВідкрили Premium — ", "\n\n👥 Uživatelé za období\nOtevřeli Premium — ", "\n\n👥 Users in this period\nOpened Premium — "),
    STARTED("\nНачали пробу — ", "\nПочали пробний період — ", "\nZahájili zkušební období — ", "\nStarted trial — "),
    COMPLETED("\nЗавершили 7 дней — ", "\nЗавершили 7 днів — ", "\nDokončili 7 dní — ", "\nCompleted 7 days — "),
    CONVERTED("\nИз завершивших уже оплатили — ", "\nЗ них уже оплатили — ", "\nZ nich už zaplatili — ", "\nOf those, already paid — "),
    METHOD("\nВыбрали банк / Stars — ", "\nОбрали банк / Stars — ", "\nZvolili banku / Stars — ", "\nSelected bank / Stars — "),
    PAYMENTS("\nПодтверждённые платежи банк / Stars — ", "\nПідтверджені платежі · банк / Stars — ", "\nPotvrzené platby · banka / Stars — ", "\nConfirmed payments · bank / Stars — "),
    COHORT("\n\n🔎 Начали пробу за период · действия за первые 7 дней", "\n\n🔎 Пробний період розпочато у вибраний період · перші 7 днів", "\n\n🔎 Prvních 7 dní zkoušek zahájených ve vybraném období", "\n\n🔎 First 7 days of trials started in this period"),
    UNIQUE("\nУникальные пользователи по функциям", "\nУнікальні користувачі за функціями", "\nUnikátní uživatelé podle funkcí", "\nUnique users by feature"),
    FILTERS("\nНастроили 2+ / 3+ / 5 фильтров — ", "\nНалаштували 2+ / 3+ / 5 фільтрів — ", "\nNastavili 2+ / 3+ / 5 filtrů — ", "\nSet up 2+ / 3+ / 5 filters — "),
    FAVORITES("\nДобавили в избранное — ", "\nДодали до обраного — ", "\nPřidali do oblíbených — ", "\nSaved to favorites — "),
    HISTORY("\nОткрыли историю цен — ", "\nВідкрили історію цін — ", "\nOtevřeli historii cen — ", "\nViewed price history — "),
    DROPS("\nПолучили уведомление о снижении — ", "\nОтримали сповіщення про зниження ціни — ", "\nDostali upozornění na pokles ceny — ", "\nReceived price drop alerts — "),
    SELECTION("\nПодбор · запросили / получили / повторили — ", "\nПідбір · запит / відповідь / повторний запит — ", "\nVýběr auta · žádost / odpověď / další žádost — ", "\nCar selection · requested / answered / repeated — "),
    ACTIVITY("\n\n📅 Активны / дошли до дня\n", "\n\n📅 Активні / дійшли до дня\n", "\n\n📅 Aktivní / dosáhli dne\n", "\n\n📅 Active / reached day\n"),
    SURVEYS("\n\n📝 Опросы, отправленные за период", "\n\n📝 Опитування, надіслані за період", "\n\n📝 Dotazníky odeslané za období", "\n\n📝 Surveys sent in this period"),
    LIKED("Что понравилось", "Що сподобалося", "Co se líbilo", "What users liked"),
    REASON("Почему не продлили", "Чому не продовжили", "Proč neprodloužili", "Why users did not renew"),
    EXPIRY("\n\n📊 Напоминание об окончании пробного Premium", "\n\n📊 Нагадування про завершення пробного Premium", "\n\n📊 Připomenutí konce zkušebního Premium", "\n\n📊 Premium trial expiry reminder"),
    FAILED("\nНе доставлено после трёх попыток — ", "\nНе доставлено після трьох спроб — ", "\nNedoručeno po třech pokusech — ", "\nFailed after three attempts — "),
    RECENT("\nПредварительно · отправки за выбранный период", "\nПопередні результати · надсилання за період", "\nPrůběžné výsledky · odesláno za období", "\nPreliminary · sent in this period"),
    NONE_SENT(" · отправок не было", " · повідомлень не надсилали", " · nic neodesláno", " · none sent"),
    PAID("\nУже оплатили — ", "\nУже оплатили — ", "\nUž zaplatili — ", "\nAlready paid — "),
    FINAL("\nИтог · отправки с ", "\nПідсумок · надіслано з ", "\nVýsledky · odesláno od ", "\nFinal · sent from "),
    BEGINNING("начала учёта", "початку обліку", "začátku měření", "start of tracking"),
    TO(" по ", " до ", " do ", " to "),
    INCOMPLETE(" · нет завершённых окон", " · ще немає повних 7 днів", " · zatím neuplynulo 7 dní", " · no completed 7-day periods"),
    HOURS("\nЗа 24 ч — ", "\nЗа 24 год — ", "\nDo 24 hodin — ", "\nWithin 24 hours — "),
    THREE(" · за 3 дня — ", " · за 3 дні — ", " · do 3 dnů — ", " · within 3 days — "),
    WEEK("\nКонверсия за 7 дней — ", "\nКонверсія за 7 днів — ", "\nKonverze za 7 dní — ", "\n7-day conversion — "),
    CLICKED("\nИз них после нажатия — ", "\nЗ них після натискання — ", "\nZ toho po kliknutí — ", "\nOf those, after a click — "),
    NO_CLICK(" · без нажатия — ", " · без натискання — ", " · bez kliknutí — ", " · without a click — "),
    UNTRACKED(" · без отслеживания — ", " · без відстеження — ", " · bez sledování — ", " · untracked — "),
    BANK("\n🏦 Банк — ", "\n🏦 Банк — ", "\n🏦 Banka — ", "\n🏦 Bank — "),
    SENT("\n📨 Отправлено — ", "\n📨 Надіслано — ", "\n📨 Odesláno — ", "\n📨 Sent — "),
    RENEW("\n👆 Нажали «Продолжить Premium» — ", "\n👆 Натиснули «Продовжити Premium» — ", "\n👆 Klikli na prodloužení Premium — ", "\n👆 Clicked to renew Premium — "),
    NO_DATA("нет данных", "немає даних", "bez údajů", "no data"),
    ANNOUNCEMENT("\n\n📢 Рассылка Premium", "\n\n📢 Розсилка Premium", "\n\n📢 Rozesílka Premium", "\n\n📢 Premium announcement"),
    NO_CAMPAIGN(" · за период не запускалась", " · за цей період не запускали", " · v tomto období neproběhla", " · not sent in this period"),
    SINCE_SEND(" · с момента отправки каждому", " · від надсилання кожному", " · od odeslání každému příjemci", " · since each message was sent"),
    AUDIENCE("\nВ списке / отправлено / ошибок — ", "\nУ списку / надіслано / помилок — ", "\nV seznamu / odesláno / chyb — ", "\nRecipients / sent / errors — "),
    ANNOUNCEMENT_CLICK("\nНажали кнопку анонса — ", "\nНатиснули кнопку в розсилці — ", "\nKlikli na tlačítko ve zprávě — ", "\nClicked the announcement button — "),
    AFTER_SEND("\nАктивировали пробу после отправки — ", "\nАктивували пробний період після розсилки — ", "\nZahájili zkoušku po odeslání — ", "\nStarted trial after announcement — "),
    OFFERED("\nИз получивших предложение 7 дней — ", "\nСеред тих, кому запропонували 7 днів — ", "\nZ příjemců nabídky na 7 dní — ", "\nOf those offered 7 days — "),
    ORIGIN("\nЧерез анонс / меню или команду — ", "\nЧерез розсилку / меню або команду — ", "\nPřes zprávu / nabídku či příkaz — ", "\nVia announcement / menu or command — "),
    LEGACY("\nСтарые отправки без учёта кликов — ", "\nНадіслано без відстеження натискань — ", "\nOdesláno bez sledování kliknutí — ", "\nSent without click tracking — "),
    UNKNOWN(", активаций без источника — ", ", активацій без джерела — ", ", aktivace bez zdroje — ", ", activations with unknown source — "),
    WINDOWS("\nАктивации за 24 ч / 3 дня / 7 дней — ", "\nАктивації за 24 год / 3 дні / 7 днів — ", "\nAktivace do 24 h / 3 dnů / 7 dnů — ", "\nActivations within 24h / 3 days / 7 days — "),
    PENDING("\nЕщё не прошло 7 дней у ", "\nЩе не минуло 7 днів у ", "\nOd odeslání neuplynulo 7 dní u ", "\nLess than 7 days since delivery for "),
    RECIPIENTS(" получателей", " отримувачів", " příjemců", " recipients"),
    AFTER_TRIAL("\nОплатили после активации — ", "\nОплатили після активації — ", "\nZaplatili po aktivaci — ", "\nPaid after activation — "),
    ANSWERS(" · ответили ", " · відповіли ", " · odpověděli ", " · answered ");

    private final String ru, uk, cs, en;

    PremiumReportText(String ru, String uk, String cs, String en) {
        this.ru = ru;
        this.uk = uk;
        this.cs = cs;
        this.en = en;
    }

    String in(String lang) {
        return BotActions.label(lang, ru, uk, cs, en);
    }
}
