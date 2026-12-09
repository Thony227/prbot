# prsocial_bot.py
import argparse
import html
import json
import os
import re
import time
import random
import subprocess
import unicodedata
from collections import deque
from datetime import datetime
from urllib.parse import urlparse, parse_qs, unquote
from playwright.sync_api import sync_playwright

# ==================================================
# BOT PR.SOCIAL 100% ANDROID (SANS PC) - Termux + Ubuntu (proot-distro)
# ==================================================

MODE_NAVIGATION = "adb_local"
CDP_URL = "http://127.0.0.1:9222"
ADB_PORT_PAR_DEFAUT = ""
PAQUET_CHROME = "com.android.chrome"
PAQUET_INSTAGRAM = "com.instagram.android"
INSTAGRAM_VIA_APP = True
DOSSIER_PROFIL = os.path.expanduser("~/profil_prsocial_insta")
HEADLESS = True
CONNEXION = False
CONNEXION_TERMINAL = False
USER_AGENT_MOBILE = (
    "Mozilla/5.0 (Linux; Android 13; Pixel 7) "
    "AppleWebKit/537.36 (KHTML, like Gecko) "
    "Chrome/124.0.0.0 Mobile Safari/537.36"
)

PRSOCIAL_URL = "https://pr.social/tasks?net=instagram"
NOMBRE_TACHES = 0
TIMEOUT_CHARGEMENT = 10000
TEST_INSTAGRAM = None
TEST_CLIC = False
MODE_CONTINU = True
FACTEUR_VITESSE = 0.35
PAUSE_ENTRE_TACHES_MIN = 0.15
PAUSE_ENTRE_TACHES_MAX = 0.4
DELAI_AVANT_COMMENCER = 1.0
PAUSE_TOUTES_LES_N_TACHES = 30
PAUSE_LONGUE_MIN = 30
PAUSE_LONGUE_MAX = 60
MAX_ECHECS_CONSECUTIFS = 6
MAX_REINITIALISATIONS = 5
ACTUALISATION_MIN = 3
ACTUALISATION_MAX = 5
DELAI_MAX_ACTION_APP = 18
DELAI_OUVERTURE_APP = 0.3
DELAI_REPLI_APP = 1.8
# Un like non confirmé renvoyait "ok" : pr.social refusait ensuite la vérification.
ACCEPTER_LIKE_NON_LU = False
ATTENTE_APRES_ACTION = 0.9
RAFRAICHIR_OBSTACLES = 10

PREUVES_ACTIVES = True
DOSSIER_PREUVES = "/sdcard/Pictures/PRSocial"
DOSSIER_PREUVES_LOCAL = os.path.expanduser("~/preuves_prsocial")
GARDER_PREUVES = 30

TYPES_ACTIFS = {"follow", "like", "comment", "story", "vue", "save", "repost"}
# 220/h est la limite théorique, mais Instagram bride bien avant.
MAX_ACTIONS_PAR_HEURE = 150

SEGMENTS_PUBLICATION = {"p", "reel", "reels", "tv"}
SEGMENTS_NON_PROFIL = SEGMENTS_PUBLICATION | {
    "stories", "explore", "accounts", "direct", "about", "legal", "developer", "reels",
}

TEXTES_SUIVRE = {"suivre", "follow", "s'abonner", "suivre en retour", "follow back", "s'abonner en retour"}
TEXTES_DEJA_SUIVI = {"suivi", "suivi(e)", "following", "abonné", "abonnée", "abonné(e)",
                     "demandé", "demandée", "demandé(e)", "requested"}
TEXTES_AIMER = {"j'aime", "like", "aimer"}
TEXTES_DEJA_AIME = {"je n'aime plus", "unlike", "aimé", "aimée", "liked", "ne plus aimer"}
TEXTES_ENREGISTRER = {"enregistrer", "save", "sauvegarder"}
TEXTES_DEJA_ENREGISTRE = {"supprimé des enregistrements", "retiré des enregistrements",
                          "remove from saved", "unsave", "saved"}
POPUPS_APP_FERMER = {"pas maintenant", "not now", "plus tard", "ne pas autoriser", "don't allow",
                     "refuser", "decline", "non merci", "no thanks"}
# Ces messages sont cherchés dans n'importe quel libellé (toasts, modales).
MESSAGES_BLOCAGE = ("action bloquée", "action blocked", "nous limitons certaines activités",
                    "we restrict certain activity")
# Ceux-là sont trop courants dans les légendes : on ne les lit que sur des libellés courts.
MESSAGES_BLOCAGE_COURTS = ("try again later", "réessayer plus tard", "réessayez plus tard")
TAILLE_LABEL_BLOCAGE = 70

SEL_BOUTONS_ACTION = "button:not(.trow):visible, a:visible, [role='button']:visible"
TEXTES_DEJA_PRISE = ("déjà pris cette tâche", "deja pris cette tache",
                     "vous avez déjà pris", "vous avez deja pris")

RE_PREUVE = re.compile(
    r"(capture d'[ée]cran|screenshot|tangkapan layar|"
    r"joindre (une )?(photo|capture|preuve)|ajouter (une )?(photo|capture)|"
    r"envoyer (une )?(photo|capture|preuve)|preuve (photo|visuelle|de l'action))", re.I)
# "Aucune capture d'écran n'est nécessaire" ne doit pas déclencher de capture.
RE_PREUVE_NEGATIVE = re.compile(
    r"(aucune capture|pas de capture|aucun screenshot|"
    r"n'est pas n[ée]cessaire|pas n[ée]cessaire|not required|no screenshot)", re.I)
RE_PLACES = re.compile(r"(\d+)\s*(places?|slots?)\b", re.I)
# "0 place" doit être un nombre entier : sinon "10 places" est écarté aussi.
RE_PLACES_ZERO = re.compile(r"(?<!\d)0\s*places?\b", re.I)
MESSAGES_PLACES_VIDES = (
    "toutes les places sont prises", "toutes les places sont deja prises",
    "toutes les places sont déjà prises", "plus de place", "aucune place",
    "quelqu'un vient de prendre la dernière place", "mission indisponible",
    "all the places are taken", "no places left",
)
RE_LIMITE = re.compile(
    r"(limite horaire|limite par heure|heure limite|hourly limit|"
    r"vous avez atteint la limite|limite atteinte|limite de t[âa]ches|"
    r"cette cat[ée]gorie[^.]{0,40}(reviendra|disponible|ouverte)|"
    r"trop de t[âa]ches|too many tasks)", re.I)
# Limite qui ne vise pas un type précis : tout le bot doit s'arrêter.
RE_LIMITE_GLOBALE = re.compile(
    r"(limite horaire|limite par heure|heure limite|hourly limit|"
    r"vous avez atteint la limite|limite atteinte|trop de t[âa]ches|too many tasks)", re.I)

_ADB_SERIAL = None
_DERNIERE_PREUVE = None
_PREUVES_TEMP = deque(maxlen=GARDER_PREUVES)
_LIMITES_PAR_TYPE = {}
_LIMITE_GLOBALE = 0.0
_OBSTACLES = None
_TACHES_DEPUIS_OBSTACLES = 0

def log(message):
    print(f"[{datetime.now():%H:%M:%S}] {message}", flush=True)

def norm(texte):
    return re.sub(r"\s+", " ", (texte or "").replace("’", "'").strip().lower())

# ==================================================
# LIMITES HORAIRES
# ==================================================
def bloquer_type(tache, secondes):
    if not tache:
        return
    _LIMITES_PAR_TYPE[tache] = time.time() + max(60, secondes)
    log(f"Limite horaire pour '{tache}' : type écarté {int(max(60, secondes) / 60)} min.")

def type_bloque(tache):
    fin = _LIMITES_PAR_TYPE.get(tache)
    if not fin:
        return False
    if time.time() >= fin:
        _LIMITES_PAR_TYPE.pop(tache, None)
        log(f"Type '{tache}' de nouveau disponible.")
        return False
    return True

def delai_limite(texte):
    """Lit la durée imposée par pr.social, y compris "1 h 30"."""
    t = norm(texte or "")
    heures = re.search(r"(\d{1,2})\s*(?:h\b|heures?|hour)", t)
    minutes = re.search(r"(\d{1,3})\s*(?:min|minutes?)", t)
    if heures or minutes:
        total = (int(heures.group(1)) * 3600 if heures else 0) \
            + (int(minutes.group(1)) * 60 if minutes else 0)
        return min(max(total, 60), 4 * 3600)
    return 15 * 60

def bloquer_global(secondes):
    global _LIMITE_GLOBALE
    _LIMITE_GLOBALE = time.time() + max(120, secondes)
    log(f"Limite globale affichée : pause imposée {int(max(120, secondes) / 60)} min.")

def respecter_limite_globale():
    while _LIMITE_GLOBALE > time.time():
        reste = _LIMITE_GLOBALE - time.time()
        pause_longue("Limite imposée par pr.social", reste, reste + 15)
    log("Limite globale terminée.")

def appliquer_limite(panneau, tache=None):
    secondes = panneau.get("delai_limite") or 15 * 60
    if panneau.get("limite_globale") or not tache:
        bloquer_global(secondes)
    else:
        bloquer_type(tache, secondes)

# ==================================================
# MÉMOIRE
# ==================================================
FICHIER_MEMOIRE = os.path.expanduser("~/prsocial_memoire.json")
DUREE_MEMOIRE = 6 * 3600
ANNULER_TACHES_INUTILES = True
DELAI_REESSAI_BANNIERE = 180

_MEMOIRE = None
_BANNIERE_REPRISE = 0.0
_HORODATAGE_ACTIONS = deque()

def _memoire():
    global _MEMOIRE
    if _MEMOIRE is None:
        try:
            with open(FICHIER_MEMOIRE, encoding="utf-8") as f:
                _MEMOIRE = json.load(f)
        except Exception:
            _MEMOIRE = {}
    return _MEMOIRE

def deja_fait(cle):
    t = _memoire().get((cle or "").lower())
    return bool(t and time.time() - t < DUREE_MEMOIRE)

def memoriser(cle):
    mem = _memoire()
    mem[(cle or "").lower()] = time.time()
    limite = time.time() - DUREE_MEMOIRE
    for k in [k for k, t in mem.items() if t < limite]:
        del mem[k]
    try:
        with open(FICHIER_MEMOIRE, "w", encoding="utf-8") as f:
            json.dump(mem, f)
    except Exception:
        pass

def banniere_ignoree():
    return time.time() < _BANNIERE_REPRISE

def ignorer_banniere():
    global _BANNIERE_REPRISE
    _BANNIERE_REPRISE = time.time() + DELAI_REESSAI_BANNIERE

def reprendre_banniere():
    global _BANNIERE_REPRISE
    _BANNIERE_REPRISE = 0.0

def noter_action():
    _HORODATAGE_ACTIONS.append(time.time())

def attendre_plafond():
    """Boucle : un simple if laissait repartir le bot au-dessus du plafond."""
    while True:
        while _HORODATAGE_ACTIONS and time.time() - _HORODATAGE_ACTIONS[0] > 3600:
            _HORODATAGE_ACTIONS.popleft()
        if len(_HORODATAGE_ACTIONS) < MAX_ACTIONS_PAR_HEURE:
            return
        pause_longue("Plafond horaire d'actions atteint", 120, 240)

# ==================================================
# ANDROID / TERMUX
# ==================================================
def wake_lock(activer=True):
    cmd = "termux-wake-lock" if activer else "termux-wake-unlock"
    for bin_path in (cmd, f"/data/data/com.termux/files/usr/bin/{cmd}"):
        try:
            subprocess.run([bin_path], capture_output=True, timeout=5)
            return
        except Exception:
            continue

def adb(*args, serial=None, timeout=20):
    commande = ["adb"]
    if serial:
        commande.extend(["-s", serial])
    commande.extend(args)
    try:
        r = subprocess.run(commande, capture_output=True, text=True, timeout=timeout)
        return r.returncode == 0, (r.stdout + r.stderr).strip()
    except FileNotFoundError:
        return False, "ADB introuvable : installe-le avec `apt install adb`."
    except Exception as erreur:
        return False, str(erreur)

def trouver_appareil_adb():
    ok, sortie = adb("devices")
    if not ok:
        return None, sortie
    for ligne in sortie.splitlines():
        morceaux = ligne.strip().split()
        if len(morceaux) >= 2 and morceaux[1] == "device":
            return morceaux[0], sortie
    return None, sortie

def _cible(valeur):
    return valeur if ":" in valeur else f"127.0.0.1:{valeur}"

def connecter_adb_sans_fil():
    if ADB_PORT_PAR_DEFAUT:
        ok, sortie = adb("connect", _cible(ADB_PORT_PAR_DEFAUT))
        log(sortie)
        serial, _ = trouver_appareil_adb()
        if serial:
            return serial

    print("\nAucun appareil ADB local connecté.")
    print("Active 'Débogage sans fil' dans les Options développeurs (écran partagé conseillé).")

    pair_info = input("1) Port d'appairage (vide si déjà appairé) : ").strip()
    if pair_info:
        code = input("   Code d'appairage à 6 chiffres : ").strip()
        ok, sortie = adb("pair", _cible(pair_info), code)
        log(sortie)
        if not ok:
            return None

    conn_info = input("2) Port de connexion (ex: 37549) : ").strip()
    if not conn_info:
        return None
    ok, sortie = adb("connect", _cible(conn_info))
    log(sortie)
    serial, _ = trouver_appareil_adb()
    return serial

def preparer_android():
    global _ADB_SERIAL
    wake_lock(True)

    serial, sortie = trouver_appareil_adb()
    if not serial:
        if "introuvable" in sortie.lower():
            log(sortie)
            return False
        serial = connecter_adb_sans_fil()
        if not serial:
            log("Impossible de connecter ADB en local.")
            return False

    _ADB_SERIAL = serial
    log(f"Téléphone connecté en local : {serial}")

    adb("forward", "tcp:9222", "localabstract:chrome_devtools_remote", serial=serial)
    if not devtools_joignable():
        adb("shell", "am", "start", "-n", f"{PAQUET_CHROME}/com.google.android.apps.chrome.Main",
            serial=serial)
        pause(1.5)
        adb("forward", "tcp:9222", "localabstract:chrome_devtools_remote", serial=serial)
    ok, sortie = adb("forward", "tcp:9222", "localabstract:chrome_devtools_remote", serial=serial)
    if not ok:
        log(f"Échec de la redirection du port : {sortie}")
        return False
    log("Port 9222 redirigé vers Chrome Android.")

    adb("shell", "svc", "power", "stayon", "true", serial=serial)
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP", serial=serial)
    if PREUVES_ACTIVES:
        adb("shell", "mkdir", "-p", DOSSIER_PREUVES, serial=serial)
        try:
            os.makedirs(DOSSIER_PREUVES_LOCAL, exist_ok=True)
        except Exception:
            pass
        if not os.path.isdir("/sdcard"):
            log("Note : /sdcard n'est pas visible ici, les captures seront copiées par adb pull.")
    if INSTAGRAM_VIA_APP and not verifier_injection():
        return False
    return True

def devtools_joignable():
    try:
        import urllib.request
        urllib.request.urlopen(CDP_URL + "/json/version", timeout=2).read()
        return True
    except Exception:
        return False

def verifier_injection():
    ok, sortie = adb("shell", "input", "keyevent", "KEYCODE_WAKEUP", serial=_ADB_SERIAL)
    if (not ok) or re.search(r"exception|permission|denied|inject", sortie, re.I):
        log(f"ADB ne peut PAS simuler d'appuis : {sortie[:150]}")
        log("Xiaomi/Redmi/POCO : Options développeurs > active 'Débogage USB (paramètres de sécurité)'.")
        return False
    if not ui_dump():
        log("ATTENTION : ADB n'arrive pas à lire l'écran (uiautomator dump).")
    else:
        log("Contrôle ADB OK : lecture de l'écran et appuis autorisés.")
    return True

def nettoyer_android():
    try:
        if MODE_NAVIGATION == "adb_local" and _ADB_SERIAL:
            adb("shell", "svc", "power", "stayon", "false", serial=_ADB_SERIAL)
        wake_lock(False)
    except Exception:
        pass

def capturer_ecran():
    if not _ADB_SERIAL or not PREUVES_ACTIVES:
        return None
    adb("shell", "mkdir", "-p", DOSSIER_PREUVES, serial=_ADB_SERIAL)
    chemin = f"{DOSSIER_PREUVES}/preuve_{int(time.time() * 1000)}.png"
    ok, _ = adb("shell", "screencap", "-p", chemin, serial=_ADB_SERIAL, timeout=12)
    if not ok:
        return None
    adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
        "-d", f"file://{chemin}", serial=_ADB_SERIAL)
    _PREUVES_TEMP.append(chemin)
    return chemin

def _copier_preuve_locale(chemin):
    """Playwright lit les fichiers côté proot : on rapatrie la capture par adb."""
    try:
        os.makedirs(DOSSIER_PREUVES_LOCAL, exist_ok=True)
        local = os.path.join(DOSSIER_PREUVES_LOCAL, os.path.basename(chemin))
        ok, _ = adb("pull", chemin, local, serial=_ADB_SERIAL, timeout=25)
        if ok and os.path.isfile(local):
            return local
    except Exception:
        pass
    return None

def purger_preuves():
    while len(_PREUVES_TEMP) > GARDER_PREUVES:
        vieux = _PREUVES_TEMP.popleft()
        adb("shell", "rm", "-f", vieux, serial=_ADB_SERIAL)
        try:
            os.remove(os.path.join(DOSSIER_PREUVES_LOCAL, os.path.basename(vieux)))
        except Exception:
            pass

# ==================================================
# GÉNÉRAL
# ==================================================
def pause(minimum, maximum=None):
    duree = minimum if maximum is None else random.uniform(minimum, maximum)
    time.sleep(max(0.04, duree * FACTEUR_VITESSE))

def attendre_condition(fn, timeout=3.0, intervalle=0.08):
    fin = time.time() + timeout
    while time.time() < fin:
        try:
            res = fn()
            if res:
                return res
        except Exception:
            pass
        time.sleep(intervalle)
    return None

def pause_longue(raison="Pause de régulation", minimum=None, maximum=None):
    duree = random.uniform(minimum or PAUSE_LONGUE_MIN, maximum or PAUSE_LONGUE_MAX)
    duree = min(max(duree, 5), 295)
    minutes, secondes = divmod(int(duree), 60)
    log(f"{raison} : attente de {minutes} min {secondes:02d} s...")
    time.sleep(duree)
    log("Reprise du bot !")

def devant(page):
    try:
        page.bring_to_front()
    except Exception:
        pass

def trouver_page(context, motif):
    for page in context.pages:
        try:
            if not page.is_closed() and motif in page.url.lower():
                return page
        except Exception:
            continue
    return None

def ouvrir_page(context, url, motif):
    page = None
    try:
        page = context.new_page()
        page.goto(url, wait_until="domcontentloaded", timeout=35000)
        return page
    except Exception as erreur:
        log(f"Nouvel onglet via Playwright impossible ({str(erreur)[:70]}).")
        try:
            if page and not page.is_closed():
                page.close()
        except Exception:
            pass

    if not _ADB_SERIAL:
        return None

    anciennes = list(context.pages)
    adb("shell", "am", "start", "-a", "android.intent.action.VIEW",
        "-d", f"'{url}'", "-p", PAQUET_CHROME, serial=_ADB_SERIAL)
    fin = time.time() + 20
    while time.time() < fin:
        for p in context.pages:
            try:
                if p not in anciennes and motif in p.url.lower():
                    try:
                        p.wait_for_load_state("domcontentloaded", timeout=10000)
                    except Exception:
                        pass
                    return p
            except Exception:
                continue
        time.sleep(0.3)
    return None

URLS_VIDES = ("about:blank", "chrome://newtab/", "chrome://new-tab-page/",
              "chrome-search://local-ntp/local-ntp.html", "")

def nettoyer_onglets(context, garder):
    for page in list(context.pages):
        if page is garder:
            continue
        try:
            if page.is_closed():
                continue
            url = page.url.lower()
            if "pr.social" in url or url.rstrip("/") in URLS_VIDES:
                page.close()
        except Exception:
            continue

def ouvrir_prsocial(context):
    pr = trouver_page(context, "pr.social")
    if pr is None:
        for page in context.pages:
            try:
                if not page.is_closed() and page.url.lower().rstrip("/") in URLS_VIDES:
                    log("Ouverture de PR.SOCIAL dans l'onglet vide existant...")
                    page.goto(PRSOCIAL_URL, wait_until="domcontentloaded", timeout=35000)
                    pr = page
                    break
            except Exception:
                continue
    if pr is None:
        log("Ouverture de PR.SOCIAL...")
        pr = ouvrir_page(context, PRSOCIAL_URL, "pr.social")
        if pr is None:
            return None
    nettoyer_onglets(context, pr)
    devant(pr)
    pause(0.3, 0.5)
    return pr

def lire_texte(pr, selecteur="#app"):
    try:
        loc = pr.locator(selecteur).first
        if loc.count():
            return norm(loc.inner_text())
    except Exception:
        pass
    return ""

def panneau_visible(pr):
    try:
        ov = pr.locator(".ov[data-go='feed'], .ov")
        for i in range(min(ov.count(), 3)):
            if ov.nth(i).is_visible():
                return True
    except Exception:
        pass
    return False

def fermer_panneau(pr):
    try:
        if panneau_visible(pr):
            pr.keyboard.press("Escape")
            attendre_condition(lambda: not panneau_visible(pr), timeout=0.8, intervalle=0.06)
        if panneau_visible(pr):
            try:
                pr.locator(".ov[data-go='feed']").first.click(position={"x": 5, "y": 5}, timeout=2000)
                attendre_condition(lambda: not panneau_visible(pr), timeout=0.8, intervalle=0.06)
            except Exception:
                pass
        return not panneau_visible(pr)
    except Exception:
        return False

# ==================================================
# TYPAGE
# ==================================================
def type_tache(texte):
    if not texte:
        return None
    t = norm(texte)[:120]
    t = re.sub(r"@[a-z0-9._]+", " ", t)
    if re.search(r"\b(youtube|tiktok|snapchat|telegram|twitter|facebook|"
                 r"twitch|discord|threads|spotify|vk|reddit|github)\b", t):
        return None
    if re.search(r"\b(comment|comments|commenter|commentaire|commentaires|commentez)\b", t):
        return "comment"
    if re.search(r"\b(repost|reposter|republication|repartager|repostez)\b", t):
        return "repost"
    if re.search(r"\b(enregistrer|sauvegarder|save|enregistrez)\b", t):
        return "save"
    if re.search(r"\b(story|stories)\b", t):
        return "story"
    # "aimer" AVANT "voir" : "voir la publication puis aimer" doit rester un like.
    if re.search(r"\b(like|likes|j'aime|aimer|aimez|aime)\b", t):
        return "like"
    if re.search(r"\b(vue|vues|view|views|regarder|regardez|voir|watch)\b", t):
        return "vue"
    if re.search(r"\b(abonnement|abonnements|s'abonner|abonner|suivre|follow)\b", t):
        return "follow"
    return None

def est_tache_valide(texte):
    t = type_tache(texte)
    return t if (t and t in TYPES_ACTIFS) else None

def duree_demandee(texte):
    t = norm(texte)
    m = re.search(r"(\d{1,3})\s*(s|sec|secondes?|seconds?)\b", t)
    if m:
        return min(max(int(m.group(1)), 2), 60)
    if re.search(r"jusqu'[àa] la fin|en entier|enti[èe]rement|jusqu'au bout", t):
        return 15
    return 5

def normaliser_url(href):
    href = (href or "").strip()
    if href.startswith("//"):
        href = "https:" + href
    elif href.startswith("instagram.com") or href.startswith("www.instagram.com"):
        href = "https://" + href
    try:
        parsed = urlparse(href)
        if "l.instagram.com" in parsed.netloc.lower():
            cible = parse_qs(parsed.query).get("u", [None])[0]
            if cible:
                href = unquote(cible)
    except Exception:
        pass
    return href

def analyser_lien_instagram(href):
    href = normaliser_url(href)
    try:
        parsed = urlparse(href)
    except Exception:
        return None
    if "instagram.com" not in parsed.netloc.lower():
        return None

    parts = [p for p in parsed.path.split("/") if p]
    if not parts:
        return None

    p0 = parts[0].lower()
    if p0 == "stories" and len(parts) >= 2:
        if len(parts) >= 3:
            return (f"https://www.instagram.com/stories/{parts[1]}/{parts[2]}/", "story", parts[1])
        return (f"https://www.instagram.com/stories/{parts[1]}/", "story", parts[1])

    if len(parts) >= 2 and p0 in SEGMENTS_PUBLICATION:
        seg = "reel" if p0 == "reels" else p0
        return (f"https://www.instagram.com/{seg}/{parts[1]}/", "publication", None)

    if len(parts) >= 3 and parts[1].lower() in SEGMENTS_PUBLICATION:
        seg = "reel" if parts[1].lower() == "reels" else parts[1].lower()
        return (f"https://www.instagram.com/{parts[0]}/{seg}/{parts[2]}/", "publication", parts[0])

    if p0 in SEGMENTS_NON_PROFIL:
        return None

    return (f"https://www.instagram.com/{parts[0]}/", "profil", parts[0])

# ==================================================
# LECTURE DU PANNEAU
# ==================================================
JS_LIRE_PANNEAU = r"""() => {
    const ov = document.querySelector('.ov');
    if (!ov) return null;
    const texte = (ov.innerText || '');
    const champFichier = !!ov.querySelector('input[type="file"]');
    const liens = Array.from(ov.querySelectorAll('a[href*="instagram.com"]'))
        .map(a => a.getAttribute('href') || '').filter(Boolean);
    let commentaire = '', noeudCommentaire = null;
    for (const el of ov.querySelectorAll('[class*="quote"], [class*="code"], code, [class*="comment"], blockquote')) {
        const t = (el.innerText || '').replace(/\s+/g, ' ').trim();
        if (t && t.length < 400 && !/^(commentaire|comment)\b/i.test(t)) {
            commentaire = t; noeudCommentaire = el; break;
        }
    }
    const boutons = Array.from(ov.querySelectorAll('button, a, [role="button"]'))
        .map(b => ((b.innerText || '') + ' ' + (b.getAttribute('aria-label') || '')).replace(/\s+/g, ' ').trim());
    return { texte, champFichier, liens, commentaire, boutons };
}"""

JS_PLACES_PRISES = r"""() => {
    const ov = document.querySelector('.ov');
    const t = ((ov ? ov.innerText : document.body.innerText) || '').replace(/\s+/g, ' ').toLowerCase();
    const textes = ['toutes les places sont prises', 'toutes les places sont deja prises',
                    'toutes les places sont déjà prises', 'plus de place', 'aucune place',
                    "quelqu'un vient de prendre la dernière place",
                    'mission indisponible', 'all the places are taken', 'no places left'];
    return textes.some(m => t.includes(m)) || /(?<!\d)0\s*places?\b/.test(t);
}"""

def places_prises(pr):
    try:
        return bool(pr.evaluate(JS_PLACES_PRISES))
    except Exception:
        return False

def attendre_panneau_ou_place(pr, timeout=6.0):
    """Rend 'prise' dès qu'une place est perdue, sinon le panneau lu (ou None).

    Attendre le panneau au lieu d'un délai fixe évite de cliquer dans le vide
    quand la connexion est lente, sans pour autant rater une place déjà prise.
    """
    fin = time.time() + timeout
    while time.time() < fin:
        if places_prises(pr):
            return "prise"
        if panneau_visible(pr) or bouton_visible(pr, r"\b(commencer|continuer|v[ée]rifier)\b"):
            panneau = lire_panneau(pr)
            if panneau is not None:
                return panneau
        time.sleep(0.08)
    return None

def sauter_place_prise(pr, mission_id=None, ignorees=None):
    """Place perdue : pr.social propose lui-même "Tâche suivante", on l'utilise."""
    if mission_id and ignorees is not None:
        ignorees.add(mission_id)
    if cliquer_tache_suivante(pr):
        log("Place déjà prise : tâche suivante.")
        return True
    fermer_panneau(pr)
    log("Place déjà prise : panneau refermé.")
    return False

def lire_panneau(pr):
    try:
        brut = pr.evaluate(JS_LIRE_PANNEAU)
    except Exception:
        brut = None
    if not brut:
        return None

    texte = brut.get("texte") or ""
    t = norm(texte)
    panneau = {
        "texte": texte,
        "t_normalise": t,
        "type": type_tache(texte),
        "preuve": (bool(brut.get("champFichier"))
                   or (bool(RE_PREUVE.search(texte))
                       and not RE_PREUVE_NEGATIVE.search(texte))),
        "commentaire": re.sub(r"\s+", " ", brut.get("commentaire") or "").strip().strip("«»\"“”'")[:300],
        "duree": duree_demandee(texte),
        "liens": [],
        "places": None,
        "places_vides": any(m in t for m in MESSAGES_PLACES_VIDES) or bool(RE_PLACES_ZERO.search(t)),
        "limite": bool(RE_LIMITE.search(texte)),
        "limite_globale": bool(RE_LIMITE_GLOBALE.search(texte)),
        "delai_limite": delai_limite(texte),
        "continuer": False,
        "verifier": False,
    }

    m = RE_PLACES.search(texte)
    if m:
        panneau["places"] = int(m.group(1))
        if panneau["places"] == 0:
            panneau["places_vides"] = True

    for href in brut.get("liens") or []:
        info = analyser_lien_instagram(href)
        if info and info not in panneau["liens"]:
            panneau["liens"].append(info)

    libelles = " | ".join(norm(b) for b in (brut.get("boutons") or []))
    panneau["continuer"] = bool(re.search(r"\bcontinuer\b", libelles))
    panneau["verifier"] = bool(re.search(r"\bv[ée]rifier\b", libelles))
    return panneau

def decrire_panneau(panneau):
    if not panneau:
        return "panneau illisible"
    morceaux = [f"type={panneau['type'] or '?'}"]
    if panneau["liens"]:
        morceaux.append("cible=" + panneau["liens"][0][0].split("instagram.com")[-1])
    morceaux.append("preuve=" + ("OUI" if panneau["preuve"] else "non"))
    if panneau["places"] is not None:
        morceaux.append(f"places={panneau['places']}")
    if panneau["commentaire"]:
        morceaux.append("commentaire=" + panneau["commentaire"][:40])
    if panneau["type"] == "vue":
        morceaux.append(f"duree={panneau['duree']}s")
    return " | ".join(morceaux)

def panneau_est_valide(panneau):
    if panneau is None:
        return True
    if panneau["places_vides"]:
        return False
    return panneau["type"] is not None and bool(panneau["liens"])

def construire_actions(panneau):
    if not panneau:
        return []
    t = panneau["type"]
    profils = [l for l in panneau["liens"] if l[1] == "profil"]
    pubs = [l for l in panneau["liens"] if l[1] == "publication"]
    stories = [l for l in panneau["liens"] if l[1] == "story"]

    veut_suivre = bool(re.search(r"\b(abonnement|abonnements|s'abonner|abonner|suivre|follow)\b",
                                 panneau["t_normalise"]))
    actions = []

    if t == "story":
        for href, _, pseudo in (stories or profils):
            actions.append({"href": href, "action": "story",
                            "duree": panneau["duree"], "pseudo": pseudo})
        return actions

    cible = pubs[0] if pubs else (profils[0] if profils else None)
    if cible is None:
        return []

    if cible[1] == "profil":
        actions.append({"href": cible[0], "action": "follow", "duree": 0, "pseudo": cible[2]})
        if pubs and t in ("like", "comment", "save"):
            actions.append({"href": pubs[0][0], "action": t, "duree": panneau["duree"], "pseudo": None})
        return actions

    if t in ("like", "comment", "save", "repost", "vue"):
        if veut_suivre and profils:
            actions.append({"href": profils[0][0], "action": "follow", "duree": 0, "pseudo": profils[0][2]})
        actions.append({"href": cible[0], "action": t, "duree": panneau["duree"], "pseudo": None})
        return actions

    actions.append({"href": cible[0], "action": "follow", "duree": 0, "pseudo": cible[2]})
    return actions

# ==================================================
# ACTIONS SUR PR.SOCIAL
# ==================================================
def bouton_visible(pr, motif, selecteur=SEL_BOUTONS_ACTION):
    try:
        loc = pr.locator(selecteur).filter(has_text=re.compile(motif, re.I))
        return loc.count() > 0
    except Exception:
        return False

def cliquer_bouton_texte(pr, motif, description, timeout=TIMEOUT_CHARGEMENT, silencieux=False,
                         selecteur=SEL_BOUTONS_ACTION):
    try:
        bouton = pr.locator(selecteur).filter(has_text=re.compile(motif, re.I)).first
        bouton.wait_for(state="visible", timeout=timeout)
        try:
            bouton.scroll_into_view_if_needed()
        except Exception:
            pass
        bouton.click(timeout=timeout)
        log(f"Bouton '{description}' cliqué.")
        return True
    except Exception as erreur:
        if not silencieux:
            log(f"Impossible de cliquer sur '{description}' : {str(erreur)[:80]}")
        return False

def cliquer_tache_suivante(pr):
    if not cliquer_bouton_texte(pr, r"t[âa]che suivante", "Tâche suivante", timeout=3000, silencieux=True):
        return False
    attendre_condition(
        lambda: not bouton_visible(pr, r"t[âa]che suivante")
        and (bouton_visible(pr, r"\b(commencer|continuer)\b")
             or not panneau_visible(pr)
             or pr.locator("#app button.trow:visible").count() > 0),
        timeout=2.5,
    )
    return True

def tache_deja_prise(pr):
    texte = lire_texte(pr, ".ov")
    return any(m in texte for m in TEXTES_DEJA_PRISE)

def cliquer_commencer(pr):
    debut = time.time()
    try:
        bouton = pr.locator(SEL_BOUTONS_ACTION).filter(has_text=re.compile(r"\bcommencer\b", re.I)).first
        bouton.wait_for(state="visible", timeout=TIMEOUT_CHARGEMENT)
        attendre_condition(
            lambda: bouton.is_enabled() and bouton.get_attribute("aria-disabled") != "true",
            timeout=12.0, intervalle=0.05,
        )
    except Exception:
        pass
    reste = DELAI_AVANT_COMMENCER - (time.time() - debut)
    if reste > 0:
        time.sleep(reste * max(FACTEUR_VITESSE, 0.4))
    return cliquer_bouton_texte(pr, r"\bcommencer\b", "Commencer")

JS_BANNIERE_CONTINUER = r"""() => {
    const norm = s => (s || '').replace(/’/g, "'").replace(/\s+/g, ' ').trim().toLowerCase();
    const isVis = (el) => {
        if (!el) return false;
        const st = window.getComputedStyle(el);
        if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) === 0) return false;
        const r = el.getBoundingClientRect();
        return r.width > 0 && r.height > 0;
    };
    document.querySelectorAll('[data-bot-continuer]').forEach(e => e.removeAttribute('data-bot-continuer'));
    const libelles = ['continuer', 'continue', 'reprendre'];
    let meilleur = null;
    for (const el of document.querySelectorAll('button, a, [role="button"], div, span')) {
        if (!isVis(el) || !libelles.includes(norm(el.innerText))) continue;
        let carte = el.parentElement, texte = '';
        for (let i = 0; i < 6 && carte; i++) {
            const t = norm(carte.innerText);
            if (t.includes('en cours')) { texte = t; break; }
            carte = carte.parentElement;
        }
        const dansPanneau = !!el.closest('.ov');
        if (!texte && dansPanneau) continue;
        if (!meilleur || (meilleur.dansPanneau && !dansPanneau)) meilleur = { el, texte, dansPanneau };
        if (!dansPanneau) break;
    }
    if (!meilleur) return { found: false, cardText: '' };
    meilleur.el.setAttribute('data-bot-continuer', '1');
    return { found: true, cardText: meilleur.texte.slice(0, 300) };
}"""

def cliquer_continuer_en_cours(pr):
    try:
        info = pr.evaluate(JS_BANNIERE_CONTINUER)
    except Exception:
        info = {"found": False, "cardText": ""}
    if not info.get("found"):
        return False

    carte = info.get("cardText", "")
    if carte and est_tache_valide(carte) is None:
        log("Bannière 'Tâche en cours' ignorée (type non supporté).")
        return "ignore"

    try:
        cible = pr.locator('[data-bot-continuer="1"]').first
        try:
            cible.scroll_into_view_if_needed(timeout=2000)
        except Exception:
            pass
        cible.click(timeout=3000)
        log("Bouton 'Continuer' (tâche en cours) cliqué.")
        return True
    except Exception:
        pass
    try:
        if pr.evaluate("() => { const e = document.querySelector('[data-bot-continuer]'); if (e) { e.click(); return true; } return false; }"):
            log("Bouton 'Continuer' (tâche en cours) cliqué (JS).")
            return True
    except Exception:
        pass
    return False

def _cliquer_texte(pr, motif, description):
    if cliquer_bouton_texte(pr, motif, description, timeout=2000, silencieux=True):
        return True
    try:
        el = pr.get_by_text(re.compile(motif, re.I)).first
        if el.count() > 0 and el.is_visible():
            el.click(timeout=2000)
            log(f"'{description}' cliqué.")
            return True
    except Exception:
        pass
    return False

def annuler_tache(pr):
    motif_oui = r"^\s*oui,?\s*annuler\s*$"
    if not bouton_visible(pr, r"oui,?\s*annuler"):
        if not bouton_visible(pr, r"annuler (la|cette) t[âa]che"):
            return False
        if not _cliquer_texte(pr, r"^\s*annuler (la|cette) t[âa]che\s*$", "Annuler la tâche"):
            return False
        attendre_condition(lambda: bouton_visible(pr, r"oui,?\s*annuler"), timeout=1.5)
    if not _cliquer_texte(pr, motif_oui, "Oui, annuler"):
        log("Confirmation d'annulation introuvable.")
        return False
    attendre_condition(lambda: not bouton_visible(pr, r"oui,?\s*annuler")
                       and not bouton_visible(pr, r"garder la t[âa]che"), timeout=2.5)
    log("Tâche annulée.")
    return True

JS_COPIER = r"""(texte) => {
    const ov = document.querySelector('.ov');
    const marques = /(cop(y|ier|iar|ié)|salin|clipboard|duplicate)/i;
    const attributs = (el) => [
        el.getAttribute('aria-label') || '',
        el.getAttribute('title') || '',
        el.getAttribute('data-copy') || '',
        (el.getAttribute('class') || (el.className && el.className.baseVal) || ''),
        el.id || ''
    ].join(' ');

    if (ov) {
        // 1. bouton dont l'attribut, la classe ou le libellé évoque la copie
        for (const el of ov.querySelectorAll('button, [role="button"], a, span, svg, i')) {
            if (marques.test(attributs(el)) || el.hasAttribute('data-copy')) {
                const cible = el.closest('button, [role="button"], a') || el;
                cible.click();
                return 'icone';
            }
        }
        // 2. bouton collé au bloc de commentaire
        for (const el of ov.querySelectorAll('[class*="quote"], [class*="code"], code, [class*="comment"], blockquote')) {
            const t = (el.innerText || '').trim();
            if (!t || t.length > 400) continue;
            let parent = el;
            for (let i = 0; i < 3 && parent; i++) {
                const b = parent.querySelector('button, [role="button"]');
                if (b) { b.click(); return 'proche'; }
                parent = parent.parentElement;
            }
        }
    }
    // 3. copie forcée
    const ta = document.createElement('textarea');
    ta.value = texte;
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    document.body.appendChild(ta);
    ta.focus();
    ta.select();
    let ok = false;
    try { ok = document.execCommand('copy'); } catch (e) { ok = false; }
    ta.remove();
    return ok ? 'forcee' : 'echec';
}"""

def copier_commentaire(pr, texte):
    if not texte:
        return False
    try:
        res = pr.evaluate(JS_COPIER, texte)
    except Exception:
        res = "echec"
    if res == "echec":
        log("Copie du commentaire impossible.")
        return False
    log(f"Commentaire copié ({res}).")
    return True

# ==================================================
# LECTURE D'ÉCRAN ANDROID
# ==================================================
def ui_dump(toutes=False):
    chemin = "/data/local/tmp/ui_prsocial.xml"
    options = ["--windows ", ""] if not toutes else ["--windows ", "", "--compressed ", ""]
    for option in options:
        _, xml = adb(
            "shell",
            f"rm -f {chemin}; uiautomator dump {option}{chemin} >/dev/null 2>&1; cat {chemin} 2>/dev/null",
            serial=_ADB_SERIAL, timeout=9,
        )
        if "<hierarchy" in xml:
            return xml
    return ""

def noeuds_detail(xml):
    res = []
    for n in re.findall(r"<node [^>]*>", xml):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
        if not b:
            continue
        x1, y1, x2, y2 = map(int, b.groups())
        if x2 <= x1 or y2 <= y1:
            continue

        def attr(nom):
            m = re.search(rf'\s{nom}="([^"]*)"', n)
            return html.unescape(m.group(1)) if m else ""

        res.append({
            "x1": x1, "y1": y1, "x2": x2, "y2": y2,
            "txt": norm(attr("text")), "desc": norm(attr("content-desc")),
            "resid": attr("resource-id").lower(), "pkg": attr("package").lower(),
            "cls": attr("class").lower(),
            "selected": attr("selected").lower() == "true",
            "checked": attr("checked").lower() == "true",
            "clickable": attr("clickable").lower() == "true",
            "cx": (x1 + x2) // 2, "cy": (y1 + y2) // 2,
        })
    return res

RE_COMPTEUR_FIN = re.compile(r"[\s,.:;|·-]*\d[\d\s., ]*(?:k|m|md|mil)?\s*$")

def _etat_like_label(label):
    if not label or len(label) > 40:
        return None
    base = RE_COMPTEUR_FIN.sub("", label).strip()
    if not base or len(base) > 30 or re.search(r"\d", base):
        return None
    if re.match(r"^(je n'aime plus|ne plus aimer|unlike|liked|vous aimez|you liked)\b", base) \
            or re.match(r"^aim[ée]e?$", base):
        return "aime"
    if re.match(r"^(j'aime|aimer|like)\b", base):
        return "aimer"
    return None

RE_SUIVRE_PREFIXE = re.compile(r"^(suivre|follow|s'abonner)\b")

def _etat_follow_label(label, bouton, id_follow):
    if not label or len(label) > 25 or re.search(r"\d", label):
        return None
    if label in TEXTES_SUIVRE:
        return "suivre"
    if label in TEXTES_DEJA_SUIVI and (bouton or id_follow):
        return "suivi"
    if (bouton or id_follow) and RE_SUIVRE_PREFIXE.match(label):
        return "suivre"
    return None

def _est_element_instagram(e):
    if e.get("pkg") and e["pkg"] != PAQUET_INSTAGRAM:
        return False
    return e["cy"] > 0

_TAILLE_ECRAN = None

def taille_ecran():
    global _TAILLE_ECRAN
    if _TAILLE_ECRAN:
        return _TAILLE_ECRAN
    ok, sortie = adb("shell", "wm", "size", serial=_ADB_SERIAL)
    m = re.findall(r"(\d+)x(\d+)", sortie) if ok else []
    _TAILLE_ECRAN = tuple(map(int, m[-1])) if m else (1080, 2400)
    return _TAILLE_ECRAN

def zone_instagram(ns):
    larg, haut = taille_ecran()
    zone = None
    for e in ns:
        if e.get("pkg") != PAQUET_INSTAGRAM:
            continue
        if zone is None:
            zone = [e["x1"], e["y1"], e["x2"], e["y2"]]
        else:
            zone = [min(zone[0], e["x1"]), min(zone[1], e["y1"]), max(zone[2], e["x2"]), max(zone[3], e["y2"])]
    if not zone:
        return (0, 0, larg, haut)
    return (max(0, zone[0]), max(0, zone[1]), min(larg, zone[2]), min(haut, zone[3]))

def detecter_follow(ns):
    cands = []
    for e in ns:
        if not _est_element_instagram(e):
            continue
        bouton = e["clickable"] or "button" in e["cls"]
        resid = e["resid"]
        id_follow = ("follow" in resid and "button" in resid
                     and not any(k in resid for k in ("count", "text", "label", "stat")))
        for label in (e["txt"], e["desc"]):
            etat = _etat_follow_label(label, bouton, id_follow)
            if etat:
                cands.append((e["cy"], e["cx"], etat))
                break
    if not cands:
        return None, None
    cands.sort()
    y, x, etat = cands[0]
    return etat, (x, y)

def detecter_like(ns):
    cands = []
    larg, haut = taille_ecran()
    zone = zone_instagram(ns)
    zy1, zy2 = zone[1], zone[3]
    for e in ns:
        if not _est_element_instagram(e) or "notification" in e["resid"]:
            continue
        resid = e["resid"]
        id_like = "like" in resid and not any(
            k in resid for k in ("count", "text", "label", "likes", "liker", "comment"))
        etat = _etat_like_label(e["txt"]) or _etat_like_label(e["desc"])
        ressemble_bouton = e["clickable"] or "button" in e["cls"] or "imageview" in e["cls"] or id_like
        faible = False
        if etat is not None and not ressemble_bouton:
            largeur, hauteur = e["x2"] - e["x1"], e["y2"] - e["y1"]
            if e["desc"] and _etat_like_label(e["desc"]) == etat \
                    and 25 <= largeur <= 0.45 * larg and 25 <= hauteur <= 0.2 * haut:
                faible = True
            else:
                etat = None
        if etat is None and id_like:
            etat = "aime" if (e["selected"] or e["checked"]) else "aimer"
        if etat == "aimer" and (e["selected"] or e["checked"]):
            etat = "aime"
        if etat is None:
            continue
        hors_media = 0 if (zy1 - 40 <= e["cy"] <= zy2 + 40) else 1
        priorite = 0 if (id_like and "button" in resid) else (2 if faible else 1)
        cands.append((hors_media, priorite, e["cy"], e["cx"], etat))
    if not cands:
        return None, None
    cands.sort()
    _, _, y, x, etat = cands[0]
    return etat, (x, y)

def detecter_enregistrer(ns):
    for e in ns:
        if not _est_element_instagram(e):
            continue
        for label in (e["txt"], e["desc"]):
            if not label:
                continue
            if label in TEXTES_DEJA_ENREGISTRE:
                return "enregistre", (e["cx"], e["cy"])
            if label in TEXTES_ENREGISTRER:
                return "enregistrer", (e["cx"], e["cy"])
    return None, None

def bouton_message_present(ns):
    _, haut = taille_ecran()
    for e in ns:
        if not _est_element_instagram(e) or e["cy"] > haut * 0.45:
            continue
        for label in (e["txt"], e["desc"]):
            if label in ("message", "envoyer un message", "message direct"):
                return True
    return False

def feuille_commentaires_ouverte(ns):
    _, haut = taille_ecran()
    titre = champ = False
    for e in ns:
        if not _est_element_instagram(e):
            continue
        label = e["txt"] or e["desc"]
        if label in ("commentaires", "comments") and e["cy"] < haut * 0.35:
            titre = True
        elif label in ("ajouter un commentaire", "add a comment"):
            champ = True
    return titre and champ

def champ_commentaire(ns):
    for e in ns:
        if not _est_element_instagram(e):
            continue
        for label in (e["txt"], e["desc"]):
            if label in ("ajouter un commentaire", "add a comment", "commenter", "comment"):
                return (e["cx"], e["cy"])
    return None

def bouton_publier_commentaire(ns):
    for e in ns:
        if not _est_element_instagram(e):
            continue
        for label in (e["txt"], e["desc"]):
            if label in ("publier", "post", "envoyer", "send"):
                return (e["cx"], e["cy"])
    return None

def media_visible(ns):
    larg, haut = taille_ecran()
    for e in ns:
        if e.get("pkg") != PAQUET_INSTAGRAM:
            continue
        largeur, hauteur = e["x2"] - e["x1"], e["y2"] - e["y1"]
        if largeur < larg * 0.6 or hauteur < haut * 0.15 or hauteur > haut * 0.85:
            continue
        resid = e["resid"]
        if any(k in resid for k in ("avatar", "profile_picture", "button", "icon")):
            continue
        if "imageview" in e["cls"] or any(
                k in resid for k in ("photo", "media", "video", "zoomable", "carousel", "image")):
            return True
    return False

def remonter_haut(ns):
    zx1, zy1, zx2, zy2 = zone_instagram(ns)
    cx, h = (zx1 + zx2) // 2, zy2 - zy1
    adb("shell", "input", "swipe", str(cx), str(zy1 + int(h * 0.35)),
        str(cx), str(zy1 + int(h * 0.75)), "180", serial=_ADB_SERIAL)

_AIDE_PERMISSION_AFFICHEE = False

def appuyer(x, y, methode=0):
    global _AIDE_PERMISSION_AFFICHEE
    x, y = int(x), int(y)
    if methode == 1:
        args = ("shell", "input", "swipe", str(x), str(y), str(x), str(y), "80")
    elif methode == 2:
        args = ("shell", "input", "touchscreen", "tap", str(x), str(y))
    else:
        args = ("shell", "input", "tap", str(x), str(y))
    ok, sortie = adb(*args, serial=_ADB_SERIAL)
    if (not ok) or re.search(r"exception|permission|denied|inject", sortie, re.I):
        log(f"Appui ADB refusé : {sortie[:100]}")
        if not _AIDE_PERMISSION_AFFICHEE:
            _AIDE_PERMISSION_AFFICHEE = True
            log("Xiaomi/Redmi/POCO : Options développeurs > active 'Débogage USB (paramètres de sécurité)'.")
        return False
    return True

def _cmd_appui(x, y, methode=0):
    x, y = int(x), int(y)
    if methode == 1:
        return f"input swipe {x} {y} {x} {y} 80"
    if methode == 2:
        return f"input touchscreen tap {x} {y}"
    return f"input tap {x} {y}"

RE_NOMBRE = re.compile(r"^(\d[\d\s., ]*)$")

def lire_compteur_like(ns, pos_like):
    if not pos_like:
        return None
    hx, hy = pos_like
    meilleur = None
    for e in ns:
        if e.get("pkg") != PAQUET_INSTAGRAM:
            continue
        m = RE_NOMBRE.match(e["txt"] or e["desc"] or "")
        if not m or abs(e["cy"] - hy) > 60 or not (hx < e["cx"] <= hx + 220):
            continue
        chiffres = re.sub(r"\D", "", m.group(1))
        if chiffres and (meilleur is None or e["cx"] - hx < meilleur[0]):
            meilleur = (e["cx"] - hx, int(chiffres))
    return meilleur[1] if meilleur else None

def obstacles_fenetres(force=False):
    """Fenêtres flottantes posées sur l'écran. Mise en cache : coûteuse à lire."""
    global _OBSTACLES, _TACHES_DEPUIS_OBSTACLES
    if _OBSTACLES is not None and not force and _TACHES_DEPUIS_OBSTACLES < RAFRAICHIR_OBSTACLES:
        _TACHES_DEPUIS_OBSTACLES += 1
        return _OBSTACLES
    try:
        xml = ui_dump(toutes=True)
        boites = {}
        if xml:
            for e in noeuds_detail(xml):
                pkg = e.get("pkg")
                if not pkg or pkg == PAQUET_INSTAGRAM or pkg in ("com.android.systemui", "android"):
                    continue
                b = boites.setdefault(pkg, [e["x1"], e["y1"], e["x2"], e["y2"]])
                b[0], b[1], b[2], b[3] = min(b[0], e["x1"]), min(b[1], e["y1"]), max(b[2], e["x2"]), max(b[3], e["y2"])
        larg, haut = taille_ecran()
        _OBSTACLES = [tuple(b) for b in boites.values()
                      if (b[2] - b[0]) * (b[3] - b[1]) < 0.9 * larg * haut]
    except Exception:
        _OBSTACLES = []
    _TACHES_DEPUIS_OBSTACLES = 0
    return _OBSTACLES

def _hors_obstacles(x, y, obstacles, marge=30):
    return not any(ox1 - marge <= x <= ox2 + marge and oy1 - marge <= y <= oy2 + marge
                   for ox1, oy1, ox2, oy2 in obstacles)

def centre_media(ns, zone, href="", obstacles=(), decalage=0):
    x1, y1, x2, y2 = zone
    lz, hz = max(1, x2 - x1), max(1, y2 - y1)
    reel = "/reel/" in href or "/tv/" in href
    cadre, fractions = (x1, y1, x2, y2), (0.45, 0.6, 0.3, 0.75) if reel else (0.4, 0.3, 0.5, 0.2)
    if not reel:
        meilleur, aire_max = None, 0
        for e in ns:
            if e.get("pkg") != PAQUET_INSTAGRAM:
                continue
            largeur, hauteur = e["x2"] - e["x1"], e["y2"] - e["y1"]
            if largeur < lz * 0.6 or hauteur < hz * 0.15 or hauteur > hz * 0.85:
                continue
            resid = e["resid"]
            if any(k in resid for k in ("avatar", "profile_picture", "button", "icon")):
                continue
            est_media = "imageview" in e["cls"] or any(
                k in resid for k in ("photo", "media", "video", "zoomable", "carousel", "image"))
            if est_media and largeur * hauteur > aire_max:
                meilleur, aire_max = e, largeur * hauteur
        if meilleur:
            cadre = (meilleur["x1"], meilleur["y1"], meilleur["x2"], meilleur["y2"])
            fractions = (0.6, 0.8, 0.4, 0.9, 0.25)
    cx1, cy1, cx2, cy2 = cadre
    points = []
    for ry in fractions:
        for rx in (0.5, 0.3, 0.7):
            x = min(max(cx1 + (cx2 - cx1) * rx, x1 + 20), x2 - 20)
            y = min(max(cy1 + (cy2 - cy1) * ry, y1 + 80), y2 - 80)
            points.append((int(x), int(y)))
    if not points:
        return None
    if decalage:
        points = points[decalage:] + points[:decalage]
    for x, y in points:
        if _hors_obstacles(x, y, obstacles):
            return x, y
    return points[0]

def _cmd_double_appui(zone, point=None):
    if point:
        x, y = point
    else:
        x1, y1, x2, y2 = zone
        x, y = (x1 + x2) // 2, y1 + int((y2 - y1) * 0.40)
    delai = random.randint(90, 140)
    return f"input tap {int(x)} {int(y)} & sleep 0.{delai:03d}; input tap {int(x)} {int(y)}; wait"

def agir_et_lire(commande, delai=0.4):
    global _AIDE_PERMISSION_AFFICHEE
    chemin = "/data/local/tmp/ui_prsocial.xml"
    _, sortie = adb(
        "shell",
        f"{commande}; sleep {delai}; rm -f {chemin}; uiautomator dump {chemin} >/dev/null 2>&1; "
        f"echo __XML__; cat {chemin} 2>/dev/null",
        serial=_ADB_SERIAL, timeout=20,
    )
    avant, _, xml = sortie.partition("__XML__")
    if re.search(r"exception|permission|denied|inject", avant, re.I):
        log(f"Appui ADB refusé : {avant.strip()[:100]}")
        if not _AIDE_PERMISSION_AFFICHEE:
            _AIDE_PERMISSION_AFFICHEE = True
            log("Xiaomi/Redmi/POCO : Options développeurs > active 'Débogage USB (paramètres de sécurité)'.")
        return ""
    return xml if "<hierarchy" in xml else ""

def lire_ecran(essais=3):
    for _ in range(essais):
        xml = ui_dump()
        if xml:
            ns = noeuds_detail(xml)
            if not instagram_au_premier_plan(ns):
                xml_all = ui_dump(toutes=True)
                if xml_all:
                    ns_all = noeuds_detail(xml_all)
                    if instagram_au_premier_plan(ns_all):
                        return xml_all, ns_all
            return xml, ns
        time.sleep(0.18)
    return "", []

def fermer_popups_app(ns):
    for e in ns:
        if not (e["clickable"] or "button" in e["cls"]):
            continue
        for label in (e["txt"], e["desc"]):
            if label in POPUPS_APP_FERMER:
                log(f"Fenêtre parasite fermée : '{label}'")
                appuyer(e["cx"], e["cy"])
                return True
    return False

def resume_boutons(ns, maximum=12):
    vus = []
    for e in ns:
        lbl = e["txt"] or e["desc"]
        if lbl and (e["clickable"] or "button" in e["cls"]) and lbl[:30] not in vus:
            vus.append(lbl[:30])
    return " | ".join(vus[:maximum]) if vus else "(aucun bouton lu)"

def ecran_bloque(ns):
    """Les messages longs sont fiables ; les courts ne comptent que sur des libellés brefs."""
    for e in ns:
        for label in (e["txt"], e["desc"]):
            if not label:
                continue
            if any(m in label for m in MESSAGES_BLOCAGE):
                return True
            if len(label) <= TAILLE_LABEL_BLOCAGE and any(m in label for m in MESSAGES_BLOCAGE_COURTS):
                return True
    return False

def sauver_debug_ui(xml, ns):
    try:
        if xml:
            chemin = os.path.expanduser("~/prsocial_debug_ui.xml")
            with open(chemin, "w", encoding="utf-8") as f:
                f.write(xml)
            log(f"Dernier écran sauvegardé pour diagnostic : {chemin}")
        vus = []
        for e in ns:
            lbl = e["txt"] or e["desc"]
            if lbl and (e["clickable"] or "button" in e["cls"]) and lbl not in vus:
                vus.append(lbl)
        if vus:
            log("Boutons vus à l'écran : " + " | ".join(vus[:15]))
    except Exception:
        pass

def ouvrir_lien_app(href, pseudo=None):
    cibles = []
    if pseudo and "/p/" not in href and "/reel/" not in href and "/tv/" not in href \
            and "/stories/" not in href:
        cibles.append(f"instagram://user?username={pseudo}")
    cibles.append(href)
    for cible in cibles:
        ok, sortie = adb(
            "shell", "am", "start", "-a", "android.intent.action.VIEW",
            "-d", f"'{cible}'", "-p", PAQUET_INSTAGRAM, serial=_ADB_SERIAL,
        )
        if ok and "error" not in sortie.lower() and "unable" not in sortie.lower():
            return True
    return False

def instagram_au_premier_plan(ns):
    return any(e.get("pkg") == PAQUET_INSTAGRAM for e in ns)

def lancer_instagram_secours():
    adb("shell", "monkey", "-p", PAQUET_INSTAGRAM, "-c", "android.intent.category.LAUNCHER", "1",
        serial=_ADB_SERIAL)

# ==================================================
# ACTIONS DANS L'APPLI
# ==================================================
def _preparer_ecran(href, pseudo):
    if not ouvrir_lien_app(href, pseudo):
        log("Impossible d'ouvrir l'appli Instagram.")
        return "introuvable"
    time.sleep(DELAI_OUVERTURE_APP)

    fin = time.time() + DELAI_MAX_ACTION_APP
    relances = 0
    sans_instagram = None
    essai_ig = 0
    while time.time() < fin:
        xml, ns = lire_ecran(essais=2)
        if not ns:
            time.sleep(0.15)
            continue
        if not instagram_au_premier_plan(ns):
            if sans_instagram is None:
                sans_instagram = time.time()
            if time.time() - sans_instagram > 1.5 and relances < 3:
                relances += 1
                log(f"Instagram n'est pas au premier plan : relance {relances}/3...")
                if relances >= 2:
                    lancer_instagram_secours()
                    time.sleep(0.8)
                ouvrir_lien_app(href, pseudo)
                sans_instagram = time.time()
            continue
        sans_instagram = None
        essai_ig += 1

        if ecran_bloque(ns):
            return "bloque"
        if any(e["txt"] in ("mot de passe", "password") or e["desc"] in ("mot de passe", "password") for e in ns):
            return "login"
        if fermer_popups_app(ns):
            time.sleep(0.28)
            continue
        if pseudo:
            textes = " ".join(e["txt"] + " " + e["desc"] for e in ns if e.get("pkg") == PAQUET_INSTAGRAM)
            if pseudo not in textes:
                if essai_ig == 3:
                    ouvrir_lien_app(href, pseudo)
                if essai_ig < 8:
                    time.sleep(0.15)
                    continue
        return xml, ns
    return None

def action_follow(href, pseudo, ns):
    clics = 0
    t_clic = 0.0
    scroll_fait = False
    etat = None
    fin = time.time() + DELAI_MAX_ACTION_APP
    while time.time() < fin:
        etat, pos = detecter_follow(ns)
        # Le bouton "Message" existe aussi sur les profils non suivis : il ne vaut
        # confirmation qu'après un appui sur "Suivre", sinon on conclurait "déjà" à tort.
        if etat is None and clics and bouton_message_present(ns):
            etat = "suivi"
        if etat == "suivi":
            return "ok" if clics else "deja"
        if etat == "suivre" and clics < 3:
            if clics and time.time() - t_clic < 0.5:
                time.sleep(0.12)
                continue
            clics += 1
            log(f"Appui sur 'Suivre' ({clics}/3), vérification...")
            xml = agir_et_lire(_cmd_appui(*pos, methode=(clics - 1) % 3), 0.4)
            t_clic = time.time()
            if xml:
                ns = noeuds_detail(xml)
            continue
        ecoule = time.time() - t_clic
        if etat is None and clics == 0:
            if not scroll_fait and ecoule >= DELAI_REPLI_APP:
                scroll_fait = True
                log("Bouton Suivre introuvable : retour en haut du profil...")
                remonter_haut(ns)
                time.sleep(0.3)
                xml, ns = lire_ecran(essais=2)
                continue
            if scroll_fait and ecoule >= 2 * DELAI_REPLI_APP:
                log(f"Bouton Suivre introuvable. Boutons vus : {resume_boutons(ns, 8)}")
                return "echec"
        xml, ns = lire_ecran(essais=2)
        if not ns:
            return "echec"
    etat, _ = detecter_follow(ns)
    if etat in ("suivi", "suivre") or (clics and bouton_message_present(ns)):
        return "ok"
    return "echec"

def action_like(href, ns, etat_initial, pos_initiale):
    if etat_initial == "aime":
        return "deja"

    obstacles = obstacles_fenetres()
    compteur_avant = lire_compteur_like(ns, pos_initiale)
    if not media_visible(ns):
        remonter_haut(ns)
        time.sleep(0.25)
        xml, ns = lire_ecran(essais=2)
        if not ns:
            return "echec"

    tentatives = 0
    while tentatives < 2:
        zone = zone_instagram(ns)
        point = centre_media(ns, zone, href, obstacles, decalage=tentatives)
        if point is None:
            break
        tentatives += 1
        log(f"Double-appui sur la publication ({tentatives}/2) en {point}...")
        xml = agir_et_lire(_cmd_double_appui(zone, point), 0.45)
        fin = time.time() + ATTENTE_APRES_ACTION
        etat, pos = None, pos_initiale
        while time.time() < fin:
            if xml:
                ns = noeuds_detail(xml)
                xml = ""
            etat, pos = detecter_like(ns)
            compteur_apres = lire_compteur_like(ns, pos or pos_initiale)
            if etat == "aime" or (compteur_avant is not None and compteur_apres is not None
                                  and compteur_apres > compteur_avant):
                log("J'aime CONFIRMÉ sur la publication.")
                return "ok"
            if compteur_avant is not None and compteur_apres is not None and compteur_apres < compteur_avant:
                log("Le compteur a baissé : déjà aimée, on refait un double-appui.")
                compteur_avant = compteur_apres
                break
            time.sleep(0.12)
            xml, ns = lire_ecran(essais=1)
            if not ns:
                break

    etat, pos = detecter_like(ns)
    if etat == "aime":
        return "ok"
    if pos:
        log("Double-appui non confirmé : appui unique sur le cœur...")
        xml = agir_et_lire(_cmd_appui(*pos, methode=1), 0.45)
        if xml:
            ns = noeuds_detail(xml)
        etat, _ = detecter_like(ns)
        if etat == "aime":
            log("J'aime confirmé (cœur).")
            return "ok"
    if ACCEPTER_LIKE_NON_LU:
        log("J'aime envoyé (confirmation illisible) : pr.social va vérifier.")
        return "ok"
    log("J'aime non confirmé : la tâche sera abandonnée.")
    return "echec"

def _texte_pour_saisie(texte):
    sans_accent = unicodedata.normalize("NFKD", texte).encode("ascii", "ignore").decode()
    sans_accent = re.sub(r"[\r\n]+", " ", sans_accent).strip()
    sans_accent = re.sub(r"([()<>|;&*~`'\"$#])", r"\\\1", sans_accent)
    return sans_accent.replace(" ", "%s")

def action_commentaire(href, texte, ns):
    """Colle le commentaire copié depuis le panneau, puis envoie."""
    if not texte:
        return "echec"
    pos = champ_commentaire(ns)
    if not pos:
        pos_bulle = None
        for e in ns:
            if not _est_element_instagram(e):
                continue
            if (e["txt"] or e["desc"]) in ("commenter", "comment", "commentaires", "comments") \
                    or "comment" in e["resid"]:
                pos_bulle = (e["cx"], e["cy"])
                break
        if not pos_bulle:
            return "echec"
        appuyer(*pos_bulle)
        time.sleep(0.45)
        xml, ns = lire_ecran(essais=2)
        if not ns:
            return "echec"
        pos = champ_commentaire(ns)
        if not pos:
            return "echec"

    appuyer(*pos)
    time.sleep(0.35)
    adb("shell", "input", "keyevent", "279", serial=_ADB_SERIAL)   # KEYCODE_PASTE
    time.sleep(0.4)
    xml, ns = lire_ecran(essais=2)
    if not ns:
        return "echec"

    attendu = norm(texte)[:15]
    if not (attendu and attendu in norm(" ".join(e["txt"] for e in ns))):
        log("Collage non lu : saisie directe du commentaire...")
        adb("shell", "input", "text", _texte_pour_saisie(texte), serial=_ADB_SERIAL)
        time.sleep(0.35)
        xml, ns = lire_ecran(essais=2)
        if not ns:
            return "echec"

    pos_publier = bouton_publier_commentaire(ns)
    if pos_publier:
        appuyer(*pos_publier)
    else:
        adb("shell", "input", "keyevent", "KEYCODE_ENTER", serial=_ADB_SERIAL)
    time.sleep(0.6)
    xml, ns = lire_ecran(essais=2)
    if attendu and attendu in norm(" ".join(e["txt"] for e in ns)):
        log("Commentaire publié et retrouvé à l'écran.")
    else:
        log("Commentaire envoyé.")
    return "ok"

def action_enregistrer(href, ns):
    etat, pos = detecter_enregistrer(ns)
    if etat == "enregistre":
        return "deja"
    if not pos:
        return "echec"
    appuyer(*pos)
    time.sleep(0.45)
    xml, ns = lire_ecran(essais=2)
    etat, _ = detecter_enregistrer(ns) if ns else (None, None)
    if etat == "enregistre":
        return "ok"
    log("Enregistrement non confirmé.")
    return "echec"

def action_vue(href, duree, ns):
    duree = min(max(int(duree or 0), 2), 60)
    if not media_visible(ns):
        remonter_haut(ns)
        time.sleep(0.3)
        xml, ns = lire_ecran(essais=2)
        if not ns:
            return "echec"
    log(f"Visionnage demandé : {duree} s...")
    time.sleep(max(2, duree * 0.85))
    return "ok"

def action_repost(href, ns):
    pos_partage = None
    for e in ns:
        if not _est_element_instagram(e):
            continue
        if (e["txt"] or e["desc"]) in ("partager", "share") or "share" in e["resid"]:
            pos_partage = (e["cx"], e["cy"])
            break
    if not pos_partage:
        return "echec"
    appuyer(*pos_partage)
    time.sleep(0.5)
    xml, ns = lire_ecran(essais=2)
    for e in ns:
        if not _est_element_instagram(e):
            continue
        label = e["txt"] or e["desc"]
        if label in ("republier", "repost", "reposter", "reposter sur votre profil"):
            appuyer(e["cx"], e["cy"])
            time.sleep(0.6)
            log("Repost effectué.")
            return "ok"
    log("Option 'Republier' absente : on referme le partage.")
    adb("shell", "input", "keyevent", "KEYCODE_BACK", serial=_ADB_SERIAL)
    return "echec"

def executer_action_app(href, action, texte="", duree=0, preuve=False):
    global _DERNIERE_PREUVE
    if not preuve:
        _DERNIERE_PREUVE = None
    info = analyser_lien_instagram(href)
    pseudo = info[2].lower() if (info and info[2] and action == "follow") else None

    preparation = _preparer_ecran(href, pseudo)
    if isinstance(preparation, str):
        return preparation
    if not preparation:
        return "echec"
    xml, ns = preparation

    resultat = "echec"
    if action == "follow":
        resultat = action_follow(href, pseudo, ns)
    elif action == "like":
        etat, pos = detecter_like(ns)
        resultat = action_like(href, ns, etat, pos)
    elif action == "comment":
        resultat = action_commentaire(href, texte, ns)
    elif action == "save":
        resultat = action_enregistrer(href, ns)
    elif action == "vue":
        resultat = action_vue(href, duree, ns)
    elif action == "story":
        resultat = action_vue(href, duree, ns)
    elif action == "repost":
        resultat = action_repost(href, ns)

    if resultat in ("ok", "deja"):
        if preuve and PREUVES_ACTIVES:
            capture = capturer_ecran()
            if capture:
                _DERNIERE_PREUVE = capture
                log("Preuve capturée.")
            else:
                log("Capture de preuve impossible.")
        noter_action()
    return resultat

# ==================================================
# INSTAGRAM WEB (repli)
# ==================================================
JS_FERMER_BANDEAUX = r"""() => {
    const re = /^(refuser|decline|pas maintenant|not now|plus tard|fermer|close)$/i;
    for (const el of document.querySelectorAll('button, div[role="button"]')) {
        const st = window.getComputedStyle(el);
        const r = el.getBoundingClientRect();
        if (st.display === 'none' || st.visibility === 'hidden' || r.width === 0) continue;
        const txt = (el.innerText || '').replace(/\s+/g, ' ').trim();
        if (re.test(txt)) { el.click(); return true; }
    }
    return false;
}"""

def fermer_bandeaux_instagram(insta):
    try:
        insta.evaluate(JS_FERMER_BANDEAUX)
    except Exception:
        pass

JS_ETAT_WEB = r"""(params) => {
    const isVis = (el) => {
        if (!el) return false;
        const st = window.getComputedStyle(el);
        if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) === 0) return false;
        const r = el.getBoundingClientRect();
        return r.width > 0 && r.height > 0;
    };
    const norm = s => (s || '').replace(/’/g, "'").replace(/\s+/g, ' ').trim().toLowerCase();
    const body = norm(document.body ? document.body.innerText : '');
    for (const msg of params.blocage) {
        if (body.includes(msg)) return { status: 'bloque' };
    }
    // Messages courts : on ne les accepte que sur des libellés brefs,
    // sinon une légende contenant "try again later" arrête tout.
    const courts = [];
    for (const el of document.querySelectorAll('button, [role="button"], span, div')) {
        if (!isVis(el)) continue;
        const t = norm(el.innerText);
        if (!t || t.length > 70) continue;
        courts.push(t);
        if (courts.length > 400) break;
    }
    for (const msg of params.blocageCourts) {
        if (courts.some(c => c.includes(msg))) return { status: 'bloque' };
    }
    const cible = (el) => {
        try { el.scrollIntoView({ block: 'center' }); } catch (e) {}
        const r = el.getBoundingClientRect();
        return { x: r.left + r.width / 2, y: r.top + r.height / 2 };
    };
    let followState = null, likeState = null, followPos = null, likePos = null;
    if (params.besoinFollow) {
        for (const b of document.querySelectorAll('button, div[role="button"], a[role="button"]')) {
            if (!isVis(b)) continue;
            const txt = norm(b.innerText);
            if (params.suivre.includes(txt)) { followState = 'suivre'; followPos = cible(b); break; }
            if (params.dejaSuivi.includes(txt)) { followState = 'suivi'; break; }
        }
    }
    if (params.besoinLike) {
        const cands = [];
        for (const svg of document.querySelectorAll('svg[aria-label]')) {
            const rect = svg.getBoundingClientRect();
            if (rect.width < 18 || rect.height < 18) continue;
            const label = norm(svg.getAttribute('aria-label'));
            if (params.aimer.includes(label) || params.dejaAime.includes(label)) {
                const clickable = svg.closest('button, [role="button"]') || svg.parentElement;
                if (isVis(clickable)) cands.push({ top: rect.top, label, clickable });
            }
        }
        cands.sort((a, b) => a.top - b.top);
        if (cands.length) {
            const c = cands[0];
            if (params.dejaAime.includes(c.label)) likeState = 'aime';
            else { likeState = 'aimer'; likePos = cible(c.clickable); }
        }
    }
    return { status: 'ok', followState, likeState, followPos, likePos };
}"""

def executer_action_web(insta, action, texte="", duree=0):
    besoin_follow = (action == "follow")
    besoin_like = (action == "like")
    log(f"Action Instagram Web : {action}...")
    fermer_bandeaux_instagram(insta)

    if action in ("vue", "story"):
        time.sleep(max(2, (duree or 5) * 0.85))
        return "ok"

    if action == "comment" and texte:
        try:
            boite = insta.locator('textarea[aria-label], textarea').first
            boite.click(timeout=5000)
            boite.fill(texte)
            insta.keyboard.press("Enter")
            time.sleep(0.7)
            return "ok"
        except Exception:
            return "echec"

    clics_follow = clics_like = 0
    for _ in range(16):
        try:
            if "/accounts/login" in insta.url.lower():
                return "login"
            res = insta.evaluate(JS_ETAT_WEB, {
                "blocage": list(MESSAGES_BLOCAGE),
                "blocageCourts": list(MESSAGES_BLOCAGE_COURTS),
                "besoinFollow": besoin_follow, "besoinLike": besoin_like,
                "suivre": list(TEXTES_SUIVRE), "dejaSuivi": list(TEXTES_DEJA_SUIVI),
                "aimer": list(TEXTES_AIMER), "dejaAime": list(TEXTES_DEJA_AIME),
            })
            if res.get("status") == "bloque":
                return "bloque"
            clique = False
            if besoin_follow and res.get("followState") == "suivre" and clics_follow < 3:
                pos = res.get("followPos")
                if pos:
                    insta.mouse.click(pos["x"], pos["y"])
                    clics_follow += 1
                    clique = True
            if besoin_like and res.get("likeState") == "aimer" and clics_like < 2:
                pos = res.get("likePos")
                if pos:
                    insta.mouse.click(pos["x"], pos["y"])
                    clics_like += 1
                    clique = True
            if clique:
                time.sleep(0.7)
                continue
            ok_follow = (not besoin_follow) or res.get("followState") == "suivi"
            ok_like = (not besoin_like) or res.get("likeState") == "aime"
            if ok_follow and ok_like:
                return "ok" if (clics_follow or clics_like) else "deja"
        except Exception:
            pass
        time.sleep(0.4)
    return "echec"

# ==================================================
# PREUVE ET VÉRIFICATION
# ==================================================
def assurer_preuve(demandee):
    """Ne capture que si la consigne demande une preuve, et une seule fois."""
    global _DERNIERE_PREUVE
    if not demandee or not PREUVES_ACTIVES:
        return True
    if _DERNIERE_PREUVE:
        return True
    _DERNIERE_PREUVE = capturer_ecran()
    log("Capture de preuve prise avant vérification." if _DERNIERE_PREUVE
        else "Capture de preuve impossible.")
    return bool(_DERNIERE_PREUVE)

def joindre_preuve(pr, chemin):
    if not chemin:
        return False
    candidats = []
    local = _copier_preuve_locale(chemin)
    if local:
        candidats.append(local)
    candidats.append(chemin)
    candidats.append(chemin.replace(DOSSIER_PREUVES, "/storage/emulated/0/Pictures/PRSocial"))
    try:
        entree = pr.locator(".ov input[type=file], input[type=file]").first
        if not entree.count():
            return False
        for essai in candidats:
            try:
                entree.set_input_files(essai, timeout=8000)
            except Exception:
                continue
            time.sleep(0.5)
            try:
                if pr.evaluate("""() => {
                    const i = document.querySelector('.ov input[type=file], input[type=file]');
                    return !!(i && i.files && i.files.length);
                }"""):
                    log("Capture d'écran jointe à la tâche.")
                    return True
            except Exception:
                pass
        return False
    except Exception:
        return False

def retour_chrome():
    adb("shell", "am", "start", "-n", f"{PAQUET_CHROME}/com.google.android.apps.chrome.Main",
        serial=_ADB_SERIAL)
    pause(0.3, 0.5)

def revenir_sur_prsocial(pr):
    retour_chrome()
    devant(pr)
    attendre_condition(lambda: pr.evaluate("document.visibilityState") == "visible",
                       timeout=3.5, intervalle=0.12)

def etat_prsocial(pr):
    if bouton_visible(pr, r"t[âa]che suivante"):
        return "suivante"
    if bouton_visible(pr, r"v[ée]rifier"):
        return "verifier"
    if panneau_visible(pr) and bouton_visible(pr, r"\b(commencer|continuer)\b"):
        return "etape"
    if bouton_visible(pr, r"^\s*continuer\s*$"):
        return "banniere"
    return None

def verifier_tache(pr, preuve=False):
    clics_verifier = 0
    preuve_jointe = not preuve
    for essai in range(1, 7):
        etat = attendre_condition(lambda: etat_prsocial(pr), timeout=4.5 if essai == 1 else 2.5)

        if etat == "suivante":
            cliquer_tache_suivante(pr)
            return "ok"

        if etat == "verifier":
            if not preuve_jointe:
                preuve_jointe = True
                if _DERNIERE_PREUVE:
                    joindre_preuve(pr, _DERNIERE_PREUVE)
                else:
                    log("Preuve demandée mais aucune capture disponible.")
            if clics_verifier >= 3:
                log("Vérification refusée 3 fois par pr.social.")
                return "echec"
            clics_verifier += 1
            if not cliquer_bouton_texte(pr, r"v[ée]rifier", "Vérifier"):
                continue
            attendre_condition(
                lambda: etat_prsocial(pr) in ("suivante", "etape")
                or (not panneau_visible(pr) and not bouton_visible(pr, r"v[ée]rifier")),
                timeout=6.0,
            )
            apres = etat_prsocial(pr)
            if apres == "suivante":
                cliquer_tache_suivante(pr)
                return "ok"
            if apres == "etape":
                return "suite"
            if not panneau_visible(pr) and not bouton_visible(pr, r"v[ée]rifier"):
                log("Panneau fermé après la vérification : tâche validée.")
                return "ok"
            log(f"Vérification pas encore acceptée ({clics_verifier}/3), nouvel essai...")
            time.sleep(0.6)
            continue

        if etat == "etape":
            return "suite"

        if etat == "banniere":
            res = cliquer_continuer_en_cours(pr)
            if res == "ignore":
                return "echec"
            if res is True:
                attendre_condition(lambda: panneau_visible(pr) or bouton_visible(pr, r"v[ée]rifier"),
                                   timeout=2.5)
                continue

        try:
            pr.reload(wait_until="domcontentloaded", timeout=20000)
        except Exception:
            pass
        time.sleep(0.5)
    return "echec"

def reprendre_tache_en_cours(pr):
    for essai in range(4):
        if bouton_visible(pr, r"t[âa]che suivante"):
            cliquer_tache_suivante(pr)
            return True
        if bouton_visible(pr, r"v[ée]rifier"):
            panneau = lire_panneau(pr)
            verdict = verifier_tache(pr, bool(panneau and panneau["preuve"]))
            if verdict == "ok":
                return True
            if verdict == "suite":
                continue
            return False
        if bouton_visible(pr, r"^\s*continuer\s*$"):
            res = cliquer_continuer_en_cours(pr)
            if res == "ignore":
                return False
            if res is True:
                attendre_condition(lambda: panneau_visible(pr) or bouton_visible(pr, r"v[ée]rifier"),
                                   timeout=3.0)
                continue
        if panneau_visible(pr) and bouton_visible(pr, r"^\s*continuer\s*$"):
            cliquer_bouton_texte(pr, r"^\s*continuer\s*$", "Continuer (étape)")
            attendre_condition(lambda: bouton_visible(pr, r"v[ée]rifier"), timeout=3.0)
            continue
        return False
    return False

# ==================================================
# BOUCLE PRINCIPALE
# ==================================================
_ECHECS_EN_COURS = 0

JS_LIGNES_TACHES = r"""() => {
    const isVis = (el) => {
        if (!el) return false;
        const st = window.getComputedStyle(el);
        if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) === 0) return false;
        const r = el.getBoundingClientRect();
        return r.width > 0 && r.height > 0;
    };
    return Array.from(document.querySelectorAll('#app button.trow')).map((b, idx) => ({
        idx, id: b.getAttribute('data-row') || '',
        visible: isVis(b) && !b.disabled, text: (b.innerText || '').trim()
    })).filter(x => x.visible && x.id);
}"""

def lignes_taches(pr):
    try:
        return pr.evaluate(JS_LIGNES_TACHES)
    except Exception:
        return []

def tache_disponible(pr, ignorees):
    try:
        if bouton_visible(pr, r"t[âa]che suivante") or bouton_visible(pr, r"v[ée]rifier") \
                or bouton_visible(pr, r"\bcommencer\b"):
            return True
        if not banniere_ignoree() and bouton_visible(pr, r"^\s*continuer\s*$"):
            return True
        for item in lignes_taches(pr):
            if item["id"] in ignorees:
                continue
            t = est_tache_valide(item["text"])
            if t is None or type_bloque(t):
                continue
            return True
    except Exception:
        pass
    return False

def actualiser_jusqu_a_tache(pr, context, ignorees):
    debut = time.time()
    n = 0
    while True:
        n += 1
        try:
            devant(pr)
            if "pr.social" in pr.url.lower():
                pr.reload(wait_until="domcontentloaded", timeout=20000)
            else:
                pr.goto(PRSOCIAL_URL, wait_until="domcontentloaded", timeout=20000)
        except Exception as erreur:
            log(f"Actualisation impossible ({str(erreur)[:60]}) : réouverture de pr.social...")
            nouvelle = ouvrir_prsocial(context)
            if nouvelle is not None:
                pr = nouvelle

        attendre_condition(
            lambda: pr.locator("#app button.trow:visible").count() > 0
            or bouton_visible(pr, r"^\s*continuer\s*$")
            or bouton_visible(pr, r"\b(commencer|v[ée]rifier|t[âa]che suivante)\b"),
            timeout=4.0, intervalle=0.15,
        )

        if tache_disponible(pr, ignorees):
            log(f"Tâche trouvée après {n} actualisation(s) ({int(time.time() - debut)} s).")
            return pr

        if n % 5 == 1:
            log(f"Aucune tâche : actualisation #{n} ({int(time.time() - debut)} s)...")
        if _LIMITES_PAR_TYPE:
            restant = min(v - time.time() for v in _LIMITES_PAR_TYPE.values())
            if restant > 0:
                log(f"Types en limite : encore {int(restant / 60)} min. Pause.")
                pause_longue("Attente de fin de limite horaire", restant, restant + 20)
                continue
        if n % 10 == 0 and _ADB_SERIAL:
            adb("shell", "input", "keyevent", "KEYCODE_WAKEUP", serial=_ADB_SERIAL)
        if n % 25 == 0:
            ignorees.clear()
            reprendre_banniere()
            log("Liste des tâches ignorées réinitialisée.")
        time.sleep(random.uniform(ACTUALISATION_MIN, ACTUALISATION_MAX))

def ouvrir_mission(pr, ignorees):
    if bouton_visible(pr, r"t[âa]che suivante"):
        cliquer_tache_suivante(pr)

    a_commencer = bouton_visible(pr, r"\bcommencer\b")
    a_continuer = bouton_visible(pr, r"\bcontinuer\b")
    a_verifier = bouton_visible(pr, r"v[ée]rifier")

    if panneau_visible(pr) and tache_deja_prise(pr):
        log("Tâche déjà prise : on passe à la suivante.")
        fermer_panneau(pr)
        a_commencer = a_continuer = a_verifier = False

    if panneau_visible(pr) or a_commencer or a_verifier:
        panneau = lire_panneau(pr)
        if a_commencer or a_continuer or a_verifier:
            if panneau_est_valide(panneau):
                en_cours = bool((a_continuer or a_verifier) and not a_commencer)
                log("Panneau lu : " + decrire_panneau(panneau))
                return (None, None, en_cours, panneau)
            if panneau:
                log("Tâche écartée : " + decrire_panneau(panneau))
        fermer_panneau(pr)

    if not banniere_ignoree():
        res_cont = cliquer_continuer_en_cours(pr)
        if res_cont == "ignore":
            ignorer_banniere()
        elif res_cont is True:
            attendre_condition(lambda: panneau_visible(pr) or bouton_visible(pr, r"v[ée]rifier"),
                               timeout=1.8)
            panneau = lire_panneau(pr)
            if panneau_est_valide(panneau):
                log("Tâche en cours reprise : " + decrire_panneau(panneau))
                return (None, None, True, panneau)
            ignorer_banniere()
            fermer_panneau(pr)

    attendre_condition(lambda: pr.locator("#app button.trow:visible").count() > 0, timeout=1.0)

    lignes = lignes_taches(pr)
    lignes.sort(key=lambda x: 0 if re.search(r"\b(continuer|en cours)\b", norm(x["text"])) else 1)

    for item in lignes:
        identifiant = item["id"]
        if identifiant in ignorees:
            continue
        texte = item["text"]
        en_cours = bool(re.search(r"\b(continuer|en cours)\b", norm(texte)))
        tache = est_tache_valide(texte)

        if tache is None:
            apercu = re.sub(r"\s+", " ", texte)[:50]
            log(f"Ligne ignorée (type non supporté) : {apercu}")
            ignorees.add(identifiant)
            continue
        if type_bloque(tache):
            continue

        m = re.search(r"@[A-Za-z0-9._]+", texte)
        pseudo = m.group(0) if m else None

        if (pseudo and not en_cours and tache == "follow"
                and deja_fait(f"https://www.instagram.com/{pseudo.lstrip('@')}/")):
            log(f"Déjà fait récemment, sautée : {pseudo}")
            ignorees.add(identifiant)
            continue

        try:
            ligne = pr.locator("#app button.trow").nth(item["idx"])
            ligne.scroll_into_view_if_needed()
            ligne.click(timeout=TIMEOUT_CHARGEMENT)
        except Exception:
            ignorees.add(identifiant)
            continue

        panneau = attendre_panneau_ou_place(pr, timeout=6.0)
        if panneau == "prise":
            sauter_place_prise(pr, identifiant, ignorees)
            nouveau = lire_panneau(pr)
            if nouveau and panneau_est_valide(nouveau) \
                    and bouton_visible(pr, r"\b(commencer|continuer)\b"):
                log("Tâche suivante déjà ouverte : " + decrire_panneau(nouveau))
                return (None, None, False, nouveau)
            return False
        if panneau is None:
            panneau = lire_panneau(pr)

        if tache_deja_prise(pr):
            log(f"Tâche déjà prise, sautée : {pseudo or identifiant}")
            ignorees.add(identifiant)
            fermer_panneau(pr)
            continue

        if panneau is None or not panneau["liens"]:
            log(f"Tâche sans lien exploitable, sautée : {pseudo or identifiant}")
            ignorees.add(identifiant)
            fermer_panneau(pr)
            continue

        if panneau["places_vides"]:
            sauter_place_prise(pr, identifiant, ignorees)
            nouveau = lire_panneau(pr)
            if nouveau and panneau_est_valide(nouveau) \
                    and bouton_visible(pr, r"\b(commencer|continuer)\b"):
                log("Tâche suivante déjà ouverte : " + decrire_panneau(nouveau))
                return (None, None, False, nouveau)
            return False

        if panneau["limite"]:
            appliquer_limite(panneau, tache)
            ignorees.add(identifiant)
            fermer_panneau(pr)
            continue

        if not panneau_est_valide(panneau):
            log("Tâche écartée : " + decrire_panneau(panneau))
            ignorees.add(identifiant)
            fermer_panneau(pr)
            continue

        tag = " (en cours)" if en_cours else ""
        log(f"Mission retenue{tag} : " + decrire_panneau(panneau))
        return (identifiant, pseudo, en_cours, panneau)

    log("Aucune mission exploitable dans la liste.")
    return False

def traiter_tache(pr, context, ignorees):
    global _ECHECS_EN_COURS
    devant(pr)

    if reprendre_tache_en_cours(pr):
        log("Tâche en cours terminée et validée.")
        _ECHECS_EN_COURS = 0
        pause(0.1, 0.2)
        return "ok"

    selection = ouvrir_mission(pr, ignorees)
    if selection is False:
        return "aucune"
    mission_id, pseudo, en_cours, panneau = selection
    journal = []

    def abandonner(annuler=False):
        if annuler and ANNULER_TACHES_INUTILES:
            annuler_tache(pr)
        if mission_id:
            ignorees.add(mission_id)
        fermer_panneau(pr)
        pause(0.1, 0.2)

    def bilan():
        log("Actions faites : " + (", ".join(journal) if journal else "aucune"))

    def echec_tache():
        global _ECHECS_EN_COURS
        bilan()
        if en_cours and not mission_id:
            _ECHECS_EN_COURS += 1
            if _ECHECS_EN_COURS >= 3:
                log("Tâche en cours impossible à terminer 3 fois : annulation.")
                ignorer_banniere()
                _ECHECS_EN_COURS = 0
                abandonner(annuler=True)
                return "echec"
        abandonner()
        return "echec"

    if not en_cours and bouton_visible(pr, r"\bcommencer\b"):
        pre = panneau["liens"]
        if pre and all(deja_fait(h) for h, _, _ in pre):
            log("Actions déjà faites récemment : sautée.")
            abandonner()
            return "ignore"

    if bouton_visible(pr, r"\bcommencer\b"):
        if not cliquer_commencer(pr):
            return echec_tache()
    elif bouton_visible(pr, r"v[ée]rifier"):
        en_cours = True
    elif panneau_visible(pr) and bouton_visible(pr, r"^\s*continuer\s*$"):
        en_cours = True
        cliquer_bouton_texte(pr, r"^\s*continuer\s*$", "Continuer (étape)")
    elif not panneau["liens"]:
        return echec_tache()

    # La perte de place doit être vue AVANT de dépenser l'action.
    lu = attendre_panneau_ou_place(pr, timeout=6.0)
    if lu == "prise":
        log("Toutes les places sont déjà prises : tâche suivante.")
        sauter_place_prise(pr, mission_id, ignorees)
        pause(0.05, 0.1)
        return "ignore"
    panneau = lu or lire_panneau(pr) or panneau

    if panneau["places_vides"]:
        log("Toutes les places sont déjà prises : tâche suivante.")
        sauter_place_prise(pr, mission_id, ignorees)
        pause(0.05, 0.1)
        return "ignore"
    if panneau["limite"]:
        appliquer_limite(panneau, panneau["type"])
        abandonner()
        return "ignore"
    log("Consigne après démarrage : " + decrire_panneau(panneau))

    if panneau["type"] == "comment" and panneau["commentaire"]:
        copier_commentaire(pr, panneau["commentaire"])

    actions_faites = set()
    utilise_app = bool(_ADB_SERIAL and INSTAGRAM_VIA_APP)
    preuve_demandee = panneau["preuve"]

    for _ in range(6):
        actions = construire_actions(panneau)
        if not actions:
            log("Aucune action exploitable sur cette consigne.")
            return echec_tache()

        restantes = [a for a in actions if (a["href"].lower(), a["action"]) not in actions_faites]
        if restantes:
            attendre_plafond()
            for a in restantes:
                href, action = a["href"], a["action"]

                # Relecture avant chaque geste : consigne, place et limite bougent.
                frais = lire_panneau(pr)
                if frais is not None:
                    panneau = frais
                    preuve_demandee = preuve_demandee or panneau["preuve"]
                    if panneau["places_vides"]:
                        log("Plus de place : tâche suivante.")
                        sauter_place_prise(pr, mission_id, ignorees)
                        pause(0.05, 0.1)
                        return "ignore"
                    if panneau["limite"]:
                        appliquer_limite(panneau, panneau["type"])
                        abandonner()
                        return "ignore"
                    demandees = {(x["href"].lower(), x["action"])
                                 for x in construire_actions(panneau)}
                    if (href.lower(), action) not in demandees:
                        log(f"Consigne modifiée : '{action}' n'est plus demandée, sautée.")
                        actions_faites.add((href.lower(), action))
                        continue

                if utilise_app:
                    resultat = executer_action_app(
                        href, action, panneau["commentaire"], a.get("duree", 0), preuve_demandee)
                else:
                    insta = ouvrir_page(context, href, "instagram.com")
                    if insta is None:
                        log("Impossible d'ouvrir Instagram.")
                        return echec_tache()
                    pause(0.7, 1.0)
                    resultat = executer_action_web(insta, action,
                                                   panneau["commentaire"], a.get("duree", 0))
                    try:
                        insta.close()
                    except Exception:
                        pass

                if resultat in ("login", "bloque"):
                    if utilise_app:
                        retour_chrome()
                    return resultat

                if resultat == "deja":
                    if en_cours:
                        resultat = "ok"
                    else:
                        memoriser(href)
                        if utilise_app:
                            revenir_sur_prsocial(pr)
                        abandonner(annuler=True)
                        return "ignore"

                if resultat != "ok":
                    if utilise_app:
                        revenir_sur_prsocial(pr)
                    return echec_tache()

                actions_faites.add((href.lower(), action))
                journal.append(f"{action} {href.split('instagram.com')[-1]}")

            if utilise_app:
                revenir_sur_prsocial(pr)
            else:
                devant(pr)

            panneau = lire_panneau(pr) or panneau
            preuve_demandee = preuve_demandee or panneau["preuve"]
            if panneau["places_vides"]:
                log("La place a été prise entre-temps : tâche suivante.")
                sauter_place_prise(pr, mission_id, ignorees)
                pause(0.05, 0.1)
                return "ignore"
            if panneau["limite"]:
                appliquer_limite(panneau, panneau["type"])

            restantes = [a for a in construire_actions(panneau)
                         if (a["href"].lower(), a["action"]) not in actions_faites]
            if restantes:
                continue

        # Rien à faire de plus : soit une étape suivante, soit la vérification.
        if panneau["continuer"] and not panneau["verifier"]:
            cliquer_bouton_texte(pr, r"^\s*continuer\s*$", "Continuer (étape)")
            attendre_condition(lambda: panneau_visible(pr), timeout=4.0)
            panneau = lire_panneau(pr) or panneau
            preuve_demandee = preuve_demandee or panneau["preuve"]
            if panneau["type"] == "comment" and panneau["commentaire"]:
                copier_commentaire(pr, panneau["commentaire"])
            continue

        bilan()
        assurer_preuve(preuve_demandee)
        verdict = verifier_tache(pr, preuve_demandee)
        if verdict == "ok":
            for a in actions:
                memoriser(a["href"])
            purger_preuves()
            _ECHECS_EN_COURS = 0
            return "ok"
        if verdict == "suite":
            en_cours = True
            panneau = lire_panneau(pr) or panneau
            preuve_demandee = preuve_demandee or panneau["preuve"]
            if panneau["type"] == "comment" and panneau["commentaire"]:
                copier_commentaire(pr, panneau["commentaire"])
            continue
        break

    return echec_tache()

def reinitialiser(pr, context, ignorees):
    ignorees.clear()
    reprendre_banniere()
    if not adb_vivant():
        return None
    try:
        retour_chrome()
        devant(pr)
        pr.reload(wait_until="domcontentloaded", timeout=20000)
    except Exception:
        pr = ouvrir_prsocial(context) or pr
    return pr

def adb_vivant():
    if not _ADB_SERIAL:
        return True
    ok, sortie = adb("shell", "echo", "ok", serial=_ADB_SERIAL, timeout=8)
    if ok and "ok" in sortie:
        return True
    log("ADB ne répond plus : tentative de reconnexion...")
    adb("connect", _ADB_SERIAL, timeout=10)
    adb("forward", "tcp:9222", "localabstract:chrome_devtools_remote", serial=_ADB_SERIAL)
    ok, sortie = adb("shell", "echo", "ok", serial=_ADB_SERIAL, timeout=8)
    return bool(ok and "ok" in sortie)

def demarrer_bot(context, nombre_taches):
    pr = ouvrir_prsocial(context)
    if pr is None:
        log("Impossible d'ouvrir PR.SOCIAL. Ouvre-le à la main dans Chrome puis relance.")
        return
    if "pr.social" not in pr.url.lower():
        pr.goto(PRSOCIAL_URL, wait_until="domcontentloaded")
        pause(0.8, 1.2)

    valides = 0
    echecs = 0
    reinits = 0
    blocages = 0
    ignorees = set()

    while valides < nombre_taches or MODE_CONTINU:
        respecter_limite_globale()
        limite = "∞" if MODE_CONTINU else nombre_taches
        log(f"--- Tâches validées : {valides}/{limite} ---")
        try:
            resultat = traiter_tache(pr, context, ignorees)
        except KeyboardInterrupt:
            raise
        except Exception as erreur:
            log(f"Erreur sur cette tâche : {str(erreur)[:120]}")
            resultat = "echec"
            try:
                retour_chrome()
                nouvelle = ouvrir_prsocial(context)
                if nouvelle is not None:
                    pr = nouvelle
            except Exception:
                pass

        if resultat == "login":
            log("Instagram demande une connexion : connecte-toi puis relance.")
            break

        if resultat == "bloque":
            blocages += 1
            if blocages >= 3:
                log("Instagram a limité l'action 3 fois d'affilée : arrêt de sécurité.")
                break
            pause_longue("Instagram limite temporairement les actions", 180, 360)
            continue

        if resultat == "aucune":
            pr = actualiser_jusqu_a_tache(pr, context, ignorees)
            continue

        if resultat == "echec":
            echecs += 1
            if echecs >= MAX_ECHECS_CONSECUTIFS:
                reinits += 1
                log(f"{echecs} échecs d'affilée : réinitialisation {reinits}/{MAX_REINITIALISATIONS}...")
                nouvelle = reinitialiser(pr, context, ignorees)
                if nouvelle is None:
                    log("ADB est déconnecté.")
                    break
                pr = nouvelle
                echecs = 0
                if reinits >= MAX_REINITIALISATIONS:
                    log("Arrêt : les réinitialisations n'ont rien changé.")
                    break
                pause_longue("Pause avant de reprendre", 15, 30)
            else:
                pause(0.25, 0.5)
            continue

        if resultat == "ignore":
            pause(0.05, 0.1)
            continue

        echecs = 0
        reinits = 0
        blocages = 0
        valides += 1

        if not MODE_CONTINU and valides >= nombre_taches:
            break
        if valides % PAUSE_TOUTES_LES_N_TACHES == 0:
            pause_longue(f"Palier de {valides} tâches atteint")
        else:
            pause(PAUSE_ENTRE_TACHES_MIN, PAUSE_ENTRE_TACHES_MAX)

    log(f"Terminé ! Total de tâches validées : {valides}")

# ==================================================
# CONNEXION
# ==================================================
SEL_ELEMENTS = "input:not([type=hidden]):visible, textarea:visible, button:visible, a:visible, [role=button]:visible"

def lister_elements(page):
    loc = page.locator(SEL_ELEMENTS)
    infos = []
    for i in range(min(loc.count(), 40)):
        try:
            info = loc.nth(i).evaluate(
                "e => ({tag: e.tagName.toLowerCase(), type: e.type || '', "
                "ph: e.placeholder || e.getAttribute('aria-label') || e.name || '', "
                "txt: ((e.innerText || e.value || '') + '').trim().slice(0, 40)})"
            )
        except Exception:
            info = {"tag": "?", "type": "", "ph": "", "txt": ""}
        infos.append(info)
    return loc, infos

def connexion_terminal(context):
    import getpass
    page = context.pages[0] if context.pages else context.new_page()
    page.goto("https://pr.social", wait_until="domcontentloaded")
    pause(1.5, 2.5)

    print("\nCommandes : u URL | t N texte | p N | c N | s | r | f")
    while True:
        loc, infos = lister_elements(page)
        print("\n" + "-" * 40)
        print("Page :", page.url)
        try:
            apercu = re.sub(r"\s+", " ", page.locator("body").inner_text(timeout=3000))[:300]
            print("Texte :", apercu)
        except Exception:
            pass
        for i, e in enumerate(infos):
            if e["tag"] in ("input", "textarea"):
                print(f"[{i}] champ {e['type']} ({e['ph']})")
            else:
                print(f"[{i}] {e['tag']} : {e['txt']}")

        try:
            ligne = input("\n> ").strip()
        except EOFError:
            break
        if not ligne:
            continue
        morceaux = ligne.split(maxsplit=2)
        cmd = morceaux[0].lower()
        try:
            if cmd == "f":
                log("Connexion enregistrée dans le profil.")
                break
            elif cmd == "r":
                continue
            elif cmd == "u" and len(morceaux) >= 2:
                url = ligne.split(maxsplit=1)[1]
                if not url.startswith("http"):
                    url = "https://" + url
                page.goto(url, wait_until="domcontentloaded", timeout=45000)
            elif cmd == "t" and len(morceaux) >= 3:
                loc.nth(int(morceaux[1])).fill(morceaux[2])
            elif cmd == "p" and len(morceaux) >= 2:
                loc.nth(int(morceaux[1])).fill(getpass.getpass("Mot de passe : "))
            elif cmd == "c" and len(morceaux) >= 2:
                loc.nth(int(morceaux[1])).click(timeout=8000)
            elif cmd == "s":
                chemin = "/mnt/dl/capture.png" if os.path.isdir("/mnt/dl") else os.path.expanduser("~/capture.png")
                page.screenshot(path=chemin)
                log(f"Capture enregistrée : {chemin}")
            else:
                print("Commande inconnue.")
            pause(1.5, 2.0)
        except Exception as erreur:
            print("Erreur :", str(erreur)[:150])

# ==================================================
# DIAGNOSTIC
# ==================================================
def tester_instagram(url, cliquer=False):
    global _ADB_SERIAL
    wake_lock(True)
    serial, _ = trouver_appareil_adb()
    if not serial:
        serial = connecter_adb_sans_fil()
    if not serial:
        log("ADB non connecté.")
        return
    _ADB_SERIAL = serial
    log(f"Téléphone connecté : {serial}")
    if not verifier_injection():
        return
    info = analyser_lien_instagram(url)
    if not info:
        log("Lien Instagram non reconnu.")
        return
    href, nature, pseudo = info
    log(f"Test sur {href} (nature : {nature})")
    if not ouvrir_lien_app(href, pseudo):
        log("Impossible d'ouvrir le lien.")
        return
    time.sleep(2.5)
    xml = ui_dump()
    if not xml:
        log("ÉCHEC : écran illisible.")
        return
    ns = noeuds_detail(xml)
    log(f"{len(ns)} éléments lus.")
    for e in ns:
        lbl = e["txt"] or e["desc"]
        if lbl:
            print(f"   - '{lbl[:40]}' | clic={'oui' if e['clickable'] else 'non'} | "
                  f"{e['resid'].split('/')[-1]} | pos=({e['cx']},{e['cy']})")
    print("Suivre détecté :", detecter_follow(ns))
    print("J'aime détecté :", detecter_like(ns))
    print("Point du double-appui :", centre_media(ns, zone_instagram(ns), href))
    sauver_debug_ui(xml, ns)
    if cliquer:
        action = "follow" if nature == "profil" else "like"
        log(f"Résultat : {executer_action_app(href, action, preuve=True)}")
    else:
        log("Lecture seule. Ajoute --test-clic pour cliquer.")

# ==================================================
# ARGUMENTS
# ==================================================
def lire_arguments():
    global TEST_INSTAGRAM, TEST_CLIC, INSTAGRAM_VIA_APP, MODE_NAVIGATION, NOMBRE_TACHES
    global MODE_CONTINU, HEADLESS, CONNEXION, CONNEXION_TERMINAL, FACTEUR_VITESSE, PREUVES_ACTIVES, TYPES_ACTIFS
    ap = argparse.ArgumentParser(description="Bot pr.social (Android)")
    ap.add_argument("--mode", choices=["adb_local", "chromium"])
    ap.add_argument("--taches", type=int)
    ap.add_argument("--continu", action="store_true")
    ap.add_argument("--vitesse", type=float)
    ap.add_argument("--connexion", action="store_true")
    ap.add_argument("--connexion-terminal", action="store_true")
    ap.add_argument("--instagram-web", action="store_true")
    ap.add_argument("--types", help="follow,like,comment,story,vue,save,repost")
    ap.add_argument("--sans-preuve", action="store_true")
    ap.add_argument("--test-instagram", metavar="URL")
    ap.add_argument("--test-clic", action="store_true")
    a = ap.parse_args()
    if a.test_instagram:
        TEST_INSTAGRAM = a.test_instagram
        TEST_CLIC = a.test_clic
    if a.instagram_web:
        INSTAGRAM_VIA_APP = False
    if a.mode:
        MODE_NAVIGATION = a.mode
    if a.taches:
        NOMBRE_TACHES = a.taches
        MODE_CONTINU = False
    if a.continu:
        MODE_CONTINU = True
    if a.vitesse is not None:
        FACTEUR_VITESSE = max(0.1, a.vitesse)
    if a.connexion_terminal:
        CONNEXION_TERMINAL = True
    if a.connexion:
        CONNEXION = True
        HEADLESS = False
    if a.sans_preuve:
        PREUVES_ACTIVES = False
    if a.types:
        voulus = {t.strip().lower() for t in a.types.split(",") if t.strip()}
        valides = voulus & {"follow", "like", "comment", "story", "vue", "save", "repost"}
        if valides:
            TYPES_ACTIFS = valides

def main():
    lire_arguments()
    print("=" * 50)
    print("  PR.SOCIAL - BOT PLAYWRIGHT 100% ANDROID")
    print("=" * 50)

    if TEST_INSTAGRAM:
        try:
            tester_instagram(TEST_INSTAGRAM, TEST_CLIC)
        finally:
            nettoyer_android()
        return

    try:
        if MODE_NAVIGATION == "adb_local":
            if not preparer_android():
                return
            with sync_playwright() as p:
                browser = None
                for tentative in range(1, 4):
                    try:
                        browser = p.chromium.connect_over_cdp(CDP_URL)
                        break
                    except Exception as erreur:
                        log(f"Connexion à Chrome impossible (essai {tentative}/3) : {str(erreur)[:80]}")
                        time.sleep(2)
                if browser is None:
                    log("Vérifie que Chrome est ouvert sur le téléphone.")
                    return
                if not browser.contexts:
                    log("Aucune session Chrome disponible.")
                    return
                log("Connexion locale à Chrome Android réussie.")
                demarrer_bot(browser.contexts[0], NOMBRE_TACHES)

        elif MODE_NAVIGATION == "chromium":
            wake_lock(True)
            os.makedirs(DOSSIER_PROFIL, exist_ok=True)
            with sync_playwright() as p:
                context = p.chromium.launch_persistent_context(
                    user_data_dir=DOSSIER_PROFIL, headless=HEADLESS,
                    viewport={"width": 390, "height": 844}, is_mobile=True,
                    args=["--disable-dev-shm-usage", "--disable-gpu"],
                    has_touch=True, locale="fr-FR", user_agent=USER_AGENT_MOBILE,
                )
                log("Chromium mobile autonome lancé.")
                try:
                    if CONNEXION_TERMINAL:
                        connexion_terminal(context)
                        return
                    if CONNEXION:
                        page = context.pages[0] if context.pages else context.new_page()
                        page.goto("https://pr.social", wait_until="domcontentloaded")
                        p2 = context.new_page()
                        p2.goto("https://www.instagram.com/accounts/login/", wait_until="domcontentloaded")
                        input("Connecte-toi puis appuie sur Entrée ici... ")
                        log("Connexion enregistrée. Relance sans --connexion.")
                        return
                    demarrer_bot(context, NOMBRE_TACHES)
                finally:
                    context.close()
        else:
            log(f"MODE_NAVIGATION inconnu : {MODE_NAVIGATION}")
    finally:
        nettoyer_android()

if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("\nArrêt avec CTRL+C.")
    except Exception:
        import traceback
        print("\nErreur inattendue :")
        traceback.print_exc()
        raise SystemExit(1)
