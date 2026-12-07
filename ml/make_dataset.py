"""Builds labeled planner sentences (Egyptian Arabic + English + mixed) for HorizonPlan's voice understanding.

Every line of the output is: {"text": ..., "type": "task|fixed|lesson", "name": ..., "course": ..., "lesson": ...}
- task:   work to finish (title = the sentence itself, as the app keeps it verbatim)
- fixed:  a busy time that blocks the day (name = short name, e.g. "الجيم", "work")
- lesson: a lesson of a course (course + lesson as said)

Usage: python3 ml/make_dataset.py  ->  ml/data/train.jsonl, ml/data/dev.jsonl
The hand-written real sentences in ml/data/test_real.jsonl are never used for training.
"""
import json
import os
import random

R = random.Random(7)
HERE = os.path.dirname(os.path.abspath(__file__))

# ----------------------------------------------------------------------------- slots

AR_HOURS = ["1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "٥", "٧", "٨", "٩", "١٠"]
AR_HOUR_WORDS = ["واحده", "اتنين", "تلاته", "اربعه", "خمسه", "سته", "سبعه", "تمانيه", "تسعه", "عشره", "حداشر", "اتناشر"]
EN_HOUR_WORDS = ["one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve"]
AR_PM = ["مساء", "م", "بالليل", "العصر", "بعد الضهر", "المغرب"]
AR_AM = ["الصبح", "ص", "صباحا", "الفجر"]
EN_PM = ["pm", "PM", "p.m.", "in the evening", "tonight"]
EN_AM = ["am", "AM", "a.m.", "in the morning"]
AR_DUR = ["ساعه", "ساعتين", "3 ساعات", "نص ساعه", "ساعه ونص", "ربع ساعه", "45 دقيقه", "20 دقيقه", "تلت ساعه", "٤٥ دقيقه", "ساعتين ونص", "90 دقيقه"]
EN_DUR = ["1 hour", "2 hours", "an hour", "half an hour", "45 minutes", "30 min", "90 minutes", "3 hours", "20 mins", "one hour and a half", "two hours"]
AR_DAYS = ["النهارده", "بكره", "بعد بكره", "يوم الحد", "يوم الاتنين", "يوم التلات", "الاربع", "الخميس", "الجمعه", "السبت", "الاسبوع الجاي"]
EN_DAYS = ["today", "tomorrow", "on Sunday", "on Monday", "Tuesday", "on Wednesday", "Thursday", "by Friday", "Saturday", "next week"]
AR_DEADLINE = ["لحد", "قبل", "بحد اقصى", "في موعد اقصاه", "لغايه"]
EN_DEADLINE = ["by", "before", "due", "until"]
AR_PRI = ["", "", "", " ومهم", " ضروري", " ومستعجل", " مش مهم اوي", " اولويه عاليه"]
EN_PRI = ["", "", "", " important", " urgent", " high priority", " low priority", " asap"]

AR_TASKS = [
    "اخلص البيرول موديول", "اكتب التقرير الشهري", "اراجع الفواتير", "ارد على ايميلات العملا", "اجهز العرض للعميل",
    "اظبط فاتوره زاتكا", "اصلح باج الدفع", "اكلم البنك", "اشتري هديه لماما", "انضف الشقه", "اذاكر للامتحان",
    "اخلص تاسك الكوتلن", "اعمل ريفيو للكود", "ارفع النسخه الجديده", "اكتب الكونتراكت", "احجز تذكره القطر",
    "اجيب طلبات البيت", "اغير زيت العربيه", "ادفع فاتوره النور", "اظبط السي في", "ابعت البروبوزال", "اقرا الفصل التالت",
    "اخلص الداشبورد", "اجهز البريزنتيشن", "اعمل تيست للموديول", "انقل الداتا للسيرفر", "اكتب بوست لينكدان",
    "اراجع عقد الايجار", "اخلص تقرير الضريبه", "اظبط صلاحيات اليوزرز",
    # Tech and subject words in tasks, so a course name alone never means "lesson".
    "احدث سكريبتات البايثون", "اصلح بيلد الكوتلن", "انقل موديول الاودو لفيرجن 19", "اكتب كويري SQL للتقرير",
    "اصلح باج الريأكت", "اظبط شاشه الاندرويد", "اكتب تيست الفلاتر", "اراجع شيت المحاسبه", "اترجم الايميل للانجليزي",
    "اعمل اب ديت للجافا سكريبت", "اجهز داتا ساينس ريبورت",
]
# Imperative forms ("راجع", "ذاكر") are how people often dictate; mixed with the first-person forms above.
AR_IMPERATIVE_TASKS = [
    "راجع الفواتير", "ذاكر الفصل الرابع", "حدث السيستم", "اكتب الريبورت", "اتصل بالمحاسب", "جهز الفاتوره", "صلح الباج",
    "ابعت العرض", "رتب الملفات", "حدث صفحه الموقع", "راجع الكود", "خلص التاسك", "ظبط الاعدادات", "نزل التحديث",
    "اشتري الهديه", "ذاكر الماث", "راجع عقد العميل", "حدث الداشبورد", "جدد الاشتراك", "رد على الايميلات",
]
AR_TASK_LEADS = ["", "", "عايز ", "محتاج ", "لازم ", "عاوز ", "حط مهمه ", "مهمه ", "ضيف تاسك ", "فكرني ", "ورايا ", "ضيف مهمه "]
EN_TASKS = [
    "finish the payroll module", "write the monthly report", "review the invoices", "reply to client emails",
    "prepare the client demo", "fix the payment bug", "call the bank", "buy a gift for mom", "clean the flat",
    "study for the exam", "do a code review", "deploy the new version", "draft the contract", "book the train ticket",
    "change the car oil", "pay the electricity bill", "update my CV", "send the proposal", "read chapter three",
    "finish the dashboard", "test the zatca invoice", "migrate the data", "write a LinkedIn post", "renew my passport",
    "upgrade the Python scripts", "fix the Kotlin build", "migrate the Odoo module to 19", "write the SQL query",
    "fix the React bug", "polish the Android screen", "write Flutter tests", "review the accounting sheet",
    "translate the email to English", "update the JavaScript bundle", "prepare the data science report", "bump Python3 version",
]
EN_TASK_LEADS = ["", "", "I need to ", "I have to ", "remind me to ", "add a task to ", "task: ", "todo ", "I want to ", "add task "]

AR_FIXED = [
    ("النوم", "النوم"), ("بنام", "النوم"), ("الشغل", "الشغل"), ("بشتغل", "الشغل"), ("الجيم", "الجيم"),
    ("التمرين", "التمرين"), ("المحاضره", "المحاضره"), ("الكليه", "الكليه"), ("اجتماع الفريق", "اجتماع الفريق"),
    ("الميتنج", "الميتنج"), ("السواقه", "السواقه"), ("المواصلات", "المواصلات"), ("الغدا", "الغدا"),
    ("درس القران", "درس القران"), ("الكورس", "الكورس"), ("زياره ماما", "زياره ماما"), ("الدكتور", "الدكتور"),
    ("الكوره", "الكوره"), ("السكشن", "السكشن"), ("الشغل من البيت", "الشغل من البيت"),
]
EN_FIXED = [
    ("sleep", "sleep"), ("work", "work"), ("gym", "gym"), ("the gym", "gym"), ("lecture", "lecture"),
    ("team meeting", "team meeting"), ("standup", "standup"), ("commute", "commute"), ("lunch", "lunch"),
    ("class", "class"), ("football", "football"), ("dentist", "dentist"), ("church", "church"), ("school run", "school run"),
]
AR_REPEAT = ["", "", "كل يوم", "يوميا", "كل يوم ما عدا الجمعه", "من الحد للخميس", "ايام الشغل", "كل اتنين وخميس", "كل سبت", "بكره", "النهارده"]
EN_REPEAT = ["", "", "every day", "daily", "on weekdays", "every Monday", "Monday to Friday", "every weekend", "tomorrow", "today"]

AR_COURSES = ["الكوتلن", "البايثون", "الاودو", "المحاسبه", "الانجليزي", "الجافا سكريبت", "ادارة المشاريع", "الداتا ساينس", "الريأكت", "الاندرويد", "SQL", "الفلاتر"]
EN_COURSES = ["Kotlin", "Python", "Odoo", "accounting", "English", "JavaScript", "project management", "data science", "React", "Android", "SQL", "Flutter"]
AR_LESSONS = ["الدرس الاول", "الدرس التاني", "الدرس التالت", "الدرس الرابع", "الدرس 5", "المحاضره 3", "الفصل التاني", "الموديول 4", "الحلقه 7", "الجزء الاول", "السيكشن 2", "الدرس الجاي"]
EN_LESSONS = ["lesson 1", "lesson 2", "lesson three", "chapter 4", "module 2", "episode 5", "part one", "unit 6", "section 3", "the next lesson", "lecture 7"]


def pick(xs):
    return R.choice(xs)


def ar_time(pm=None):
    h = pick(AR_HOURS + AR_HOUR_WORDS)
    style = R.random()
    if style < 0.3:
        t = f"{h}:00" if h.isdigit() else h
    elif style < 0.45:
        t = f"{h}:30" if h.isdigit() else f"{h} ونص"
    else:
        t = h
    tail = "" if pm is None else (" " + (pick(AR_PM) if pm else pick(AR_AM)))
    return t + tail


def en_time(pm=None):
    h = R.choice([str(R.randint(1, 12)), pick(EN_HOUR_WORDS)])
    t = h + R.choice(["", "", ":30", ":00", ":15"]) if h.isdigit() else h
    tail = "" if pm is None else (" " + (pick(EN_PM) if pm else pick(EN_AM)))
    return t + tail


def ar_range():
    pm = R.choice([True, False, None])
    a, b = ar_time(pm), ar_time(pm)
    return pick([f"من {a} ل {b}", f"من الساعه {a} للساعه {b}", f"من {a} لحد {b}", f"من {a} الى {b}", f"بين {a} و {b}", f"من {a} لـ {b}"])


def en_range():
    pm = R.choice([True, False, None])
    a, b = en_time(pm), en_time(pm)
    return pick([f"from {a} to {b}", f"{a} to {b}", f"between {a} and {b}", f"from {a} till {b}", f"{a} - {b}"])


def clean(s):
    return " ".join(s.split())


# ----------------------------------------------------------------------------- generators

def ar_task():
    body = pick(AR_IMPERATIVE_TASKS) if R.random() < 0.3 else pick(AR_TASK_LEADS) + pick(AR_TASKS)
    parts = [body]
    if R.random() < 0.7:
        parts.append(pick(AR_DUR))
    r = R.random()
    if r < 0.5:
        parts.append(f"{pick(AR_DEADLINE)} {pick(AR_DAYS)}")
    elif r < 0.7:
        parts.append(pick(AR_DAYS))
    if R.random() < 0.25:
        parts.append(pick([f"الساعه {ar_time(R.choice([True, False]))}", ar_range()]))
    s = " ".join(parts[:1] + R.sample(parts[1:], len(parts) - 1)) + pick(AR_PRI)
    return {"text": clean(s), "type": "task"}


def en_task():
    body = pick(EN_TASK_LEADS) + pick(EN_TASKS)
    parts = [body]
    if R.random() < 0.7:
        parts.append(pick(EN_DUR))
    r = R.random()
    if r < 0.5:
        parts.append(f"{pick(EN_DEADLINE)} {pick(EN_DAYS).replace('on ', '').replace('by ', '')}")
    elif r < 0.7:
        parts.append(pick(EN_DAYS))
    if R.random() < 0.25:
        parts.append(pick([f"at {en_time(R.choice([True, False]))}", en_range()]))
    s = " ".join(parts[:1] + R.sample(parts[1:], len(parts) - 1)) + pick(EN_PRI)
    return {"text": clean(s), "type": "task"}


def explicit_task_with_range():
    """'مهمه من 5 ل 9': a task word wins over a time range."""
    if R.random() < 0.6:
        s = f"{pick(['مهمه', 'تاسك', 'حط مهمه', 'ضيف مهمه'])} {ar_range()}" + (" " + pick(AR_TASKS) if R.random() < 0.6 else "")
    else:
        s = f"{pick(['task', 'add a task', 'todo'])} {en_range()}" + (" " + pick(EN_TASKS) if R.random() < 0.6 else "")
    return {"text": clean(s), "type": "task"}


def ar_fixed():
    said, name = pick(AR_FIXED)
    rep = pick(AR_REPEAT)
    lead = pick(["", "", "عندي ", "انا ", "ضيف ", "حط وقت ثابت ", "ثبت "])
    form = R.random()
    if form < 0.75:
        s = f"{lead}{said} {ar_range()} {rep}"
    else:
        s = f"{lead}{rep} {said} {ar_range()}"
    return {"text": clean(s), "type": "fixed", "name": name}


def en_fixed():
    said, name = pick(EN_FIXED)
    rep = pick(EN_REPEAT)
    lead = pick(["", "", "I have ", "my ", "add ", "block ", "fixed time "])
    if R.random() < 0.75:
        s = f"{lead}{said} {en_range()} {rep}"
    else:
        s = f"{lead}{rep} {said} {en_range()}"
    return {"text": clean(s), "type": "fixed", "name": name}


def ar_lesson():
    course, lesson = pick(AR_COURSES), pick(AR_LESSONS)
    dur = pick(AR_DUR) if R.random() < 0.7 else ""
    form = pick([
        f"كورس {course} {lesson} {dur}", f"{lesson} من كورس {course} {dur}", f"ضيف {lesson} لكورس {course} {dur}",
        f"عايز اذاكر {lesson} في كورس {course} {dur}", f"درس {course} {lesson} {dur}", f"كورس {course} {dur} {lesson}",
        f"{lesson} {course} {dur}", f"عندي {lesson} من كورس {course} {pick(AR_DAYS)}",
    ])
    return {"text": clean(form), "type": "lesson", "course": course, "lesson": lesson}


def en_lesson():
    course, lesson = pick(EN_COURSES), pick(EN_LESSONS)
    dur = pick(EN_DUR) if R.random() < 0.7 else ""
    form = pick([
        f"{course} course {lesson} {dur}", f"{lesson} of the {course} course {dur}", f"add {lesson} to my {course} course {dur}",
        f"study {lesson} in {course} course {dur}", f"{course} {lesson} {dur}", f"{course} course {dur} {lesson}",
        f"course {course} {lesson} {pick(EN_DAYS)}",
    ])
    return {"text": clean(form), "type": "lesson", "course": course, "lesson": lesson}


def mixed():
    """Code-switching the way people actually talk: Arabic frame, English nouns (and back)."""
    r = R.random()
    if r < 0.4:
        s = f"{pick(AR_TASK_LEADS)}{pick(EN_TASKS)} {pick(AR_DUR)} {pick(AR_DEADLINE)} {pick(AR_DAYS)}"
        return {"text": clean(s), "type": "task"}
    if r < 0.7:
        said, name = pick(EN_FIXED)
        return {"text": clean(f"{said} {ar_range()} {pick(AR_REPEAT)}"), "type": "fixed", "name": name}
    course, lesson = pick(EN_COURSES), pick(AR_LESSONS)
    return {"text": clean(f"كورس {course} {lesson} {pick(AR_DUR)}"), "type": "lesson", "course": course, "lesson": lesson}


GENERATORS = [(ar_task, 18), (en_task, 14), (explicit_task_with_range, 6), (ar_fixed, 16), (en_fixed, 12), (ar_lesson, 12), (en_lesson, 10), (mixed, 12)]


def held_out_keys():
    """Normalized keys of the real test sentences: the generator must never produce them (no leakage)."""
    from type_classifier import tokens
    path = os.path.join(HERE, "data", "test_real.jsonl")
    if not os.path.exists(path):
        return set(), tokens
    with open(path, encoding="utf-8") as f:
        return {" ".join(tokens(json.loads(line)["text"])) for line in f}, tokens


def build(n):
    pool = [g for g, w in GENERATORS for _ in range(w)]
    held, tokens = held_out_keys()
    seen, out, dropped = set(), [], 0
    while len(out) < n:
        ex = R.choice(pool)()
        key = " ".join(tokens(ex["text"]))
        if key in seen:
            continue
        if key in held:
            dropped += 1
            continue
        seen.add(key)
        out.append(ex)
    print("dropped (same as a real test sentence):", dropped)
    return out


if __name__ == "__main__":
    data = build(3600)
    R.shuffle(data)
    os.makedirs(os.path.join(HERE, "data"), exist_ok=True)
    split = int(len(data) * 0.9)
    for name, rows in [("train", data[:split]), ("dev", data[split:])]:
        with open(os.path.join(HERE, "data", f"{name}.jsonl"), "w", encoding="utf-8") as f:
            for row in rows:
                f.write(json.dumps(row, ensure_ascii=False) + "\n")
    counts = {}
    for row in data:
        counts[row["type"]] = counts.get(row["type"], 0) + 1
    print(len(data), counts)
