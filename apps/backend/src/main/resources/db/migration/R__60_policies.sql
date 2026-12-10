-- Platform-default policy documents for Ethiopia (repeatable, code-owned; Database_Design §4.18, R-09).
--
-- !!! DRAFT PLACEHOLDER — REQUIRES LEGAL REVIEW BEFORE ANY PILOT !!!
-- These texts are short plain-language placeholders written by engineering so that the consent flows can be built
-- and tested. They have not been reviewed by counsel (Ethiopia's Personal Data Protection Proclamation
-- No. 1321/2024 and any education-sector rules) and the Amharic needs native-speaker review. Replace them with a new
-- version label (never edit a published version's text: people consented to that wording) before real families use
-- the platform.
--
-- Documents: ON CONFLICT DO UPDATE (the title is code-owned). Versions: ON CONFLICT DO NOTHING, because a published
-- version is immutable; a changed text needs a new version_label.

insert into policy_documents (policy_type, country_code, title) values
  ('ACCOUNT_PARTICIPATION', 'ET', 'Your child''s school account'),
  ('MEDIA_PUBLICATION',     'ET', 'Photos and videos of your child'),
  ('TERMS',                 'ET', 'Terms of use'),
  ('PRIVACY',               'ET', 'Privacy notice')
on conflict (policy_type, country_code) where school_id is null do update
  set title = excluded.title;

insert into policy_versions (policy_document_id, version_label, language_code, content, effective_from,
                             requires_reconsent, published_at)
select d.id, v.label, v.lang, v.content, timestamptz '2026-01-01 00:00:00+00', false, timestamptz '2026-01-01 00:00:00+00'
from policy_documents d
join (values
  ('ACCOUNT_PARTICIPATION', '2026-11-draft', 'en',
   'DRAFT PLACEHOLDER - requires legal review before any pilot.' || chr(10) || chr(10) ||
   'Your child''s school uses this app for class activities, points, attendance and messages from teachers. ' ||
   'The school creates your child''s account. We keep your child''s name, class, photo (if the school adds one) ' ||
   'and school records only to run these school services. Teachers of your child''s classes and school staff can ' ||
   'see them. We do not sell them or show advertising. You can say no or change your mind at any time; ask the ' ||
   'school what happens to your child''s account if you do.'),
  ('ACCOUNT_PARTICIPATION', '2026-11-draft', 'am',
   'ረቂቅ - ከመጠቀም በፊት የሕግ ግምገማ ያስፈልገዋል።' || chr(10) || chr(10) ||
   'የልጅዎ ትምህርት ቤት ይህን መተግበሪያ ለክፍል እንቅስቃሴዎች፣ ለነጥቦች፣ ለመገኘት መዝገብ እና ከመምህራን ለሚመጡ መልዕክቶች ይጠቀማል። ' ||
   'የልጅዎን መለያ የሚፈጥረው ትምህርት ቤቱ ነው። የልጅዎን ስም፣ ክፍል፣ ፎቶ (ትምህርት ቤቱ ካከለ) እና የትምህርት ቤት መዝገቦችን ' ||
   'የምንይዘው እነዚህን የትምህርት ቤት አገልግሎቶች ለመስጠት ብቻ ነው። የልጅዎ መምህራን እና የትምህርት ቤቱ ሠራተኞች ማየት ይችላሉ። ' ||
   'አንሸጣቸውም፤ ማስታወቂያም አናሳይም። በማንኛውም ጊዜ እምቢ ማለት ወይም ሃሳብዎን መቀየር ይችላሉ።'),
  ('MEDIA_PUBLICATION', '2026-11-draft', 'en',
   'DRAFT PLACEHOLDER - requires legal review before any pilot.' || chr(10) || chr(10) ||
   'Teachers may share photos and videos of class activities in the class story and the school story. ' ||
   'Only the class''s families, students and school staff can see the class story; the school story is seen by ' ||
   'the school''s families and staff. If you say yes, photos and videos in which your child can be seen may be ' ||
   'shared there. If you say no, they will not be. You can change your answer at any time; it applies to new ' ||
   'posts.'),
  ('MEDIA_PUBLICATION', '2026-11-draft', 'am',
   'ረቂቅ - ከመጠቀም በፊት የሕግ ግምገማ ያስፈልገዋል።' || chr(10) || chr(10) ||
   'መምህራን የክፍል እንቅስቃሴዎችን ፎቶዎችና ቪዲዮዎች በክፍሉ ታሪክ እና በትምህርት ቤቱ ታሪክ ውስጥ ሊያጋሩ ይችላሉ። ' ||
   'የክፍሉን ታሪክ የሚያዩት የክፍሉ ቤተሰቦች፣ ተማሪዎች እና የትምህርት ቤቱ ሠራተኞች ብቻ ናቸው። አዎ ካሉ ልጅዎ የሚታይባቸው ' ||
   'ፎቶዎችና ቪዲዮዎች እዚያ ሊጋሩ ይችላሉ። እምቢ ካሉ አይጋሩም። መልስዎን በማንኛውም ጊዜ መቀየር ይችላሉ።'),
  ('TERMS', '2026-11-draft', 'en',
   'DRAFT PLACEHOLDER - requires legal review before any pilot.' || chr(10) || chr(10) ||
   'Use this app to follow and support your child''s learning with their school. Be respectful in messages, ' ||
   'keep your sign-in codes private and do not share other children''s photos or information outside the app. ' ||
   'The school decides who is linked to which child.'),
  ('TERMS', '2026-11-draft', 'am',
   'ረቂቅ - ከመጠቀም በፊት የሕግ ግምገማ ያስፈልገዋል።' || chr(10) || chr(10) ||
   'ይህን መተግበሪያ የልጅዎን ትምህርት ከትምህርት ቤቱ ጋር ለመከታተልና ለመደገፍ ይጠቀሙበት። በመልዕክቶች ውስጥ አክብሮት ያሳዩ፣ ' ||
   'የመግቢያ ኮዶችዎን በሚስጥር ይያዙ፣ የሌሎች ልጆችን ፎቶዎች ወይም መረጃ ከመተግበሪያው ውጭ አያጋሩ። ማን ከየትኛው ልጅ ጋር ' ||
   'እንደሚገናኝ የሚወስነው ትምህርት ቤቱ ነው።'),
  ('PRIVACY', '2026-11-draft', 'en',
   'DRAFT PLACEHOLDER - requires legal review before any pilot.' || chr(10) || chr(10) ||
   'We keep your name, phone number or email, language and the children you are linked to, so that you can sign ' ||
   'in and the school can reach you. School staff of your children''s schools can see your name and how you are ' ||
   'related to the child. We do not sell your data. Ask the school or us to see, correct or delete it.'),
  ('PRIVACY', '2026-11-draft', 'am',
   'ረቂቅ - ከመጠቀም በፊት የሕግ ግምገማ ያስፈልገዋል።' || chr(10) || chr(10) ||
   'እንዲገቡ እና ትምህርት ቤቱ እንዲያገኝዎ ስምዎን፣ ስልክ ቁጥርዎን ወይም ኢሜይልዎን፣ ቋንቋዎን እና የተገናኙባቸውን ልጆች እንይዛለን። ' ||
   'የልጆችዎ ትምህርት ቤቶች ሠራተኞች ስምዎን እና ከልጁ ጋር ያለዎትን ዝምድና ማየት ይችላሉ። መረጃዎን አንሸጥም። ' ||
   'ለማየት፣ ለማስተካከል ወይም ለማጥፋት ትምህርት ቤቱን ወይም እኛን ይጠይቁ።')
) as v (policy_type, label, lang, content) on v.policy_type = d.policy_type
where d.country_code = 'ET' and d.school_id is null
on conflict on constraint ux_policy_versions_label do nothing;

-- M27a · tutor inquiries (docs/Messaging_Rules.md R14, Spec_Review D32, D36). Two documents per country:
--   TUTOR_TERMS          accepted by a tutor before the listing can be submitted (and again after a version that requires it);
--   TUTOR_FAMILY_NOTICE  shown to the adult before the first inquiry, and at the top of every tutor conversation (both sides).
-- !!! DRAFT PLACEHOLDER: REQUIRES LEGAL REVIEW BEFORE ANY TUTOR OR FAMILY SEES IT !!! The Amharic needs native-speaker review.
-- A country without these documents cannot list tutors or open inquiries (the code refuses; it never borrows another country's
-- text). Replace a text with a new version label, never by editing a published one.

insert into policy_documents (policy_type, country_code, title) values
  ('TUTOR_TERMS',         'ET', 'Terms for tutors'),
  ('TUTOR_FAMILY_NOTICE', 'ET', 'Before you contact a tutor')
on conflict (policy_type, country_code) where school_id is null do update
  set title = excluded.title;

insert into policy_versions (policy_document_id, version_label, language_code, content, effective_from,
                             requires_reconsent, published_at)
select d.id, v.label, v.lang, v.content, timestamptz '2026-01-01 00:00:00+00', false, timestamptz '2026-01-01 00:00:00+00'
from policy_documents d
join (values
  ('TUTOR_TERMS', '2026-12-draft', 'en',
   'DRAFT: requires legal review before any tutor is listed.' || chr(10) || chr(10) ||
   'The platform lists you so that families can find you and send you a message. It does not run, supervise or guarantee ' ||
   'lessons, and it takes no part in lesson payments: you agree lessons and payment with the family yourself, outside the ' ||
   'platform. You never start a conversation: you only reply to families who contact you. For a child, the guardian is ' ||
   'present at lessons or meets you first. Never ask a child to contact you directly, never move a conversation with a ' ||
   'child to another service, and keep to the subjects and facts you were verified for. Messages can be reported and are ' ||
   'reviewed by the platform; a confirmed report suspends your listing at once and closes your conversations.'),
  ('TUTOR_TERMS', '2026-12-draft', 'am',
   'ረቂቅ - ማንኛውም አስጠኚ ከመመዝገቡ በፊት የሕግ ግምገማ ያስፈልገዋል።' || chr(10) || chr(10) ||
   'መድረኩ ቤተሰቦች እንዲያገኙዎት እና መልዕክት እንዲልኩልዎ ይዘረዝርዎታል። ትምህርቶችን አያካሂድም፣ አይቆጣጠርም ወይም ዋስትና አይሰጥም፣ ' ||
   'በትምህርት ክፍያም አይሳተፍም፤ ትምህርቱንና ክፍያውን ከቤተሰቡ ጋር ከመድረኩ ውጭ ራስዎ ይስማማሉ። ውይይት በፍጹም አይጀምሩም፤ ' ||
   'ለሚያገኙዎት ቤተሰቦች ብቻ ይመልሳሉ። ለልጅ፣ አሳዳጊው በትምህርቱ ላይ ይገኛል ወይም መጀመሪያ ያገኝዎታል። ልጅን በቀጥታ ' ||
   'እንዲያገኝዎ በፍጹም አይጠይቁ፣ ከልጅ ጋር ያለን ውይይት ወደ ሌላ አገልግሎት አያዛውሩ። መልዕክቶች ሪፖርት ሊደረጉና በመድረኩ ሊገመገሙ ይችላሉ፤ ' ||
   'የተረጋገጠ ሪፖርት ዝርዝርዎን ወዲያውኑ ያግዳል፣ ውይይቶችዎንም ይዘጋል።'),
  ('TUTOR_FAMILY_NOTICE', '2026-12-draft', 'en',
   'DRAFT: requires legal review before any family sees it.' || chr(10) || chr(10) ||
   'Tutors are independent. The platform checks a tutor''s identity and listing, but it does not run, supervise or guarantee ' ||
   'lessons and it takes no part in lesson payments: you agree lessons and payment with the tutor yourself, outside the ' ||
   'platform. For a child, be present at lessons or meet the tutor first, and meet in a public place or at home with an ' ||
   'adult present. The tutor sees only that you are a parent or a learner, the age band and the subject: never your name, ' ||
   'your child''s name, school or class unless you write them. Be careful before sharing a phone number or moving to another ' ||
   'service, never pay in advance to someone you have not met, and report anything that worries you.'),
  ('TUTOR_FAMILY_NOTICE', '2026-12-draft', 'am',
   'ረቂቅ - ማንኛውም ቤተሰብ ከማየቱ በፊት የሕግ ግምገማ ያስፈልገዋል።' || chr(10) || chr(10) ||
   'አስጠኚዎች ራሳቸውን የቻሉ ናቸው። መድረኩ የአስጠኚውን ማንነትና ዝርዝር ይፈትሻል፣ ነገር ግን ትምህርቶችን አያካሂድም፣ አይቆጣጠርም ' ||
   'ወይም ዋስትና አይሰጥም፣ በትምህርት ክፍያም አይሳተፍም፤ ትምህርቱንና ክፍያውን ከአስጠኚው ጋር ከመድረኩ ውጭ ራስዎ ይስማማሉ። ' ||
   'ለልጅ፣ በትምህርቱ ላይ ይገኙ ወይም መጀመሪያ አስጠኚውን ያግኙ፤ በሕዝብ ቦታ ወይም አዋቂ ባለበት ቤት ይገናኙ። አስጠኚው የሚያየው ' ||
   'ወላጅ ወይም ተማሪ መሆንዎን፣ የዕድሜ ክልሉንና ትምህርቱን ብቻ ነው፤ ካልጻፉት በቀር ስምዎን፣ የልጅዎን ስም፣ ትምህርት ቤት ወይም ክፍል ' ||
   'አያይም። ስልክ ቁጥር ከማጋራትዎ ወይም ወደ ሌላ አገልግሎት ከመሄድዎ በፊት ይጠንቀቁ፣ ላላገኙት ሰው አስቀድመው አይክፈሉ፣ ' ||
   'የሚያሳስብዎትን ማንኛውንም ነገር ሪፖርት ያድርጉ።')
) as v (policy_type, label, lang, content) on v.policy_type = d.policy_type
where d.country_code = 'ET' and d.school_id is null
on conflict on constraint ux_policy_versions_label do nothing;

-- M46 · individual online lessons (docs/Tutor_Marketplace.md 7.2 rule 8): TUTORING_FAMILY_NOTICE is accepted by the booking adult before
-- the first online lesson is held (and again after a version that requires it): audio and video pass through a third-party provider.
-- !!! DRAFT PLACEHOLDER: REQUIRES LEGAL REVIEW BEFORE ANY FAMILY SEES IT !!! The Amharic needs native-speaker review. A country without the
-- document cannot hold online lessons (the code refuses; it never borrows another country's text).

insert into policy_documents (policy_type, country_code, title) values
  ('TUTORING_FAMILY_NOTICE', 'ET', 'Before your first online lesson')
on conflict (policy_type, country_code) where school_id is null do update
  set title = excluded.title;

insert into policy_versions (policy_document_id, version_label, language_code, content, effective_from,
                             requires_reconsent, published_at)
select d.id, v.label, v.lang, v.content, timestamptz '2026-01-01 00:00:00+00', false, timestamptz '2026-01-01 00:00:00+00'
from policy_documents d
join (values
  ('TUTORING_FAMILY_NOTICE', '2026-12-draft', 'en',
   'DRAFT: requires legal review before any family sees it.' || chr(10) || chr(10) ||
   'Online lessons run in a video classroom of a third-party provider: the audio and video of the lesson pass through it. The ' ||
   'platform never records a lesson. The tutor sees your child''s first name only. You may watch a lesson as an observer, and a ' ||
   'child takes part from your account and device. Report anything that worries you.'),
  ('TUTORING_FAMILY_NOTICE', '2026-12-draft', 'am',
   'ረቂቅ - ማንኛውም ቤተሰብ ከማየቱ በፊት የሕግ ግምገማ ያስፈልገዋል።' || chr(10) || chr(10) ||
   'የመስመር ላይ ትምህርቶች በሦስተኛ ወገን አቅራቢ የቪዲዮ ክፍል ውስጥ ይካሄዳሉ፤ የትምህርቱ ድምፅና ቪዲዮ በእሱ በኩል ያልፋሉ። መድረኩ ' ||
   'ትምህርትን በፍጹም አይቀዳም። አስተማሪው የሚያየው የልጅዎን የመጀመሪያ ስም ብቻ ነው። ትምህርቱን በተመልካችነት መከታተል ይችላሉ፤ ' ||
   'ልጅ የሚሳተፈው ከእርስዎ መለያና መሣሪያ ነው። የሚያሳስብዎትን ማንኛውንም ነገር ሪፖርት ያድርጉ።')
) as v (policy_type, label, lang, content) on v.policy_type = d.policy_type
where d.country_code = 'ET' and d.school_id is null
on conflict on constraint ux_policy_versions_label do nothing;
