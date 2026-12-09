// The national curriculum: the platform team publishes a version (here from a CSV import), the school adopts it and maps its grade
// and subjects to it. Amharic wording is a first draft and needs a native speaker's review, like every Amharic text of the repository.

const CSV = `type,code,parent_code,subject_code,level_code,sequence,label_am,label_en,objective_type,standard_reference,age_min,age_max
LEVEL,G4,,,,1,4ኛ ክፍል,Grade 4,,,9,10
LEVEL,G5,,,,2,5ኛ ክፍል,Grade 5,,,10,11
LEVEL,G6,,,,3,6ኛ ክፍል,Grade 6,,,11,12
SUBJECT,MATH,,,,1,ሒሳብ,Mathematics,,,,
SUBJECT,ENG,,,,2,እንግሊዝኛ,English,,,,
SUBJECT,SCI,,,,3,የአካባቢ ሳይንስ,Environmental Science,,,,
SUBJECT,AMH,,,,4,አማርኛ,Amharic,,,,
TOPIC,M5-FRAC,,MATH,G5,1,ክፍልፋዮች,Fractions,,,,
OBJECTIVE,M5-FRAC-1,M5-FRAC,,,1,ተመሳሳይ ታች ያላቸውን ክፍልፋዮች መደመር,Add fractions with like denominators,OBJECTIVE,MATH.5.1,,
OBJECTIVE,M5-FRAC-2,M5-FRAC,,,2,ክፍልፋዮችን ማወዳደር,Compare simple fractions,OBJECTIVE,MATH.5.2,,
TOPIC,M5-GEO,,MATH,G5,2,ጂኦሜትሪ,Geometry,,,,
OBJECTIVE,M5-GEO-1,M5-GEO,,,1,ማዕዘኖችን መለየትና መለካት,Name and measure angles,OBJECTIVE,MATH.5.3,,
OBJECTIVE,M5-GEO-2,M5-GEO,,,2,የአራት ማዕዘን ስፋት ማግኘት,Find the area of a rectangle,OBJECTIVE,MATH.5.4,,
TOPIC,M5-DEC,,MATH,G5,3,አስርዮሽ,Decimals,,,,
OBJECTIVE,M5-DEC-1,M5-DEC,,,1,አስርዮሽ ቁጥሮችን ማንበብና መጻፍ,Read and write decimals,OBJECTIVE,MATH.5.5,,
TOPIC,E5-READ,,ENG,G5,1,ንባብ,Reading,,,,
OBJECTIVE,E5-READ-1,E5-READ,,,1,ዋና ሀሳብ መፈለግ,Find the main idea of a short text,OBJECTIVE,ENG.5.1,,
OBJECTIVE,E5-READ-2,E5-READ,,,2,አዳዲስ ቃላትን ከዐውድ መረዳት,Work out new words from context,OBJECTIVE,ENG.5.2,,
TOPIC,E5-WRITE,,ENG,G5,2,ጽሑፍ,Writing,,,,
OBJECTIVE,E5-WRITE-1,E5-WRITE,,,1,አንቀጽ መጻፍ,Write a paragraph with a topic sentence,OBJECTIVE,ENG.5.3,,
TOPIC,S5-PLANT,,SCI,G5,1,ተክሎች,Plants,,,,
OBJECTIVE,S5-PLANT-1,S5-PLANT,,,1,የተክል ክፍሎችን መግለጽ,Describe the parts of a plant,OBJECTIVE,SCI.5.1,,
OBJECTIVE,S5-PLANT-2,S5-PLANT,,,2,ተክሎች ለማደግ የሚፈልጉትን ማስረዳት,Explain what plants need to grow,OBJECTIVE,SCI.5.2,,
TOPIC,S5-WATER,,SCI,G5,2,ውሃ,Water,,,,
OBJECTIVE,S5-WATER-1,S5-WATER,,,1,የውሃ ዑደትን መግለጽ,Describe the water cycle,OBJECTIVE,SCI.5.3,,
TOPIC,A5-READ,,AMH,G5,1,ንባብ,Reading (Amharic),,,,
OBJECTIVE,A5-READ-1,A5-READ,,,1,አጭር ታሪክ ማንበብና መተረክ,Read and retell a short story,OBJECTIVE,AMH.5.1,,
`;

const SYSTEM_CODE = 'DEMO_NATIONAL';
const VERSION_LABEL = 'DEMO-2026';

export async function seedCurriculum(ctx) {
  const { c } = ctx;
  const P = ctx.platformPhone;
  const admin = ctx.as('admin');
  const sid = ctx.sid;
  ctx.area('National curriculum');

  await ctx.step('curriculum published by the platform (CSV import, activated)', async () => {
    const systems = await ctx.list(P, '/platform/curriculum/systems');
    let system = systems.find((s) => s.code === SYSTEM_CODE);
    system ??= await c.ok(P, 'POST', '/platform/curriculum/systems', { code: SYSTEM_CODE, name: 'Demo national curriculum', countryCode: ctx.country.code, description: 'An invented syllabus for the demo school.' });
    const versions = await ctx.list(P, `/platform/curriculum/versions?educationSystemId=${system.id}`);
    let version = versions.find((v) => v.versionLabel === VERSION_LABEL);
    version ??= await c.ok(P, 'POST', '/platform/curriculum/versions', {
      educationSystemId: system.id, versionLabel: VERSION_LABEL, name: 'Demo curriculum 2026', effectiveFrom: '2026-01-01', source: 'Invented for the demo', owner: 'Demo', license: 'CC0',
    });
    if (version.status === 'DRAFT') {
      const dry = await c.ok(P, 'POST', `/platform/curriculum/versions/${version.id}/import?dryRun=true`, CSV, { headers: { 'Content-Type': 'text/csv' } });
      if (dry.errorCount || dry.invalidRows) throw new Error(`curriculum CSV has problems: ${JSON.stringify(dry).slice(0, 400)}`);
      await c.ok(P, 'POST', `/platform/curriculum/versions/${version.id}/import?dryRun=false`, CSV, { headers: { 'Content-Type': 'text/csv' } });
      version = await c.ok(P, 'POST', `/platform/curriculum/versions/${version.id}/activate`);
    }
    ctx.curriculum = { system, version };
  });
  if (!ctx.curriculum) return;

  await ctx.step('school adopts it and maps grade 5 and its subjects', async () => {
    const { system, version } = ctx.curriculum;
    await c.ok(admin, 'PUT', `/schools/${sid}/curriculum/education-system`, { educationSystemId: system.id });
    const adoptions = await c.ok(admin, 'GET', `/schools/${sid}/curriculum/adoptions`);
    const list = Array.isArray(adoptions) ? adoptions : adoptions.items ?? [];
    if (!list.some((a) => a.version.id === version.id)) await c.ok(admin, 'POST', `/schools/${sid}/curriculum/adoptions`, { versionId: version.id, adoptedFrom: '2026-09-01' });
    const levels = await c.ok(admin, 'GET', `/schools/${sid}/curriculum/versions/${version.id}/levels`);
    const subjects = await c.ok(admin, 'GET', `/schools/${sid}/curriculum/versions/${version.id}/subjects`);
    const g5 = levels.find((l) => l.code === 'G5');
    await c.ok(admin, 'PUT', `/schools/${sid}/curriculum/mappings/grade-levels/${ctx.grade.id}`, { academicLevelId: g5.id });
    ctx.curriculum.subjects = {};
    for (const [code, subject] of Object.entries(ctx.subjects)) {
      const target = subjects.find((s) => s.code === code);
      ctx.curriculum.subjects[code] = target;
      await c.ok(admin, 'PUT', `/schools/${sid}/curriculum/mappings/subjects/${subject.id}`, { curriculumSubjectId: target.id });
    }
  });

  await ctx.step('objectives looked up for tagging', async () => {
    const found = {};
    for (const code of ['M5-FRAC-1', 'M5-FRAC-2', 'M5-GEO-1', 'M5-GEO-2', 'M5-DEC-1', 'E5-READ-1', 'E5-READ-2', 'E5-WRITE-1', 'S5-PLANT-1', 'S5-PLANT-2', 'S5-WATER-1', 'A5-READ-1']) {
      const hits = await c.ok(admin, 'GET', `/schools/${sid}/curriculum/objectives/search?q=${encodeURIComponent(code)}`);
      const list = Array.isArray(hits) ? hits : hits.items ?? [];
      const hit = list.find((o) => o.code === code);
      if (hit) found[code] = hit;
    }
    ctx.objectives = found;
    if (Object.keys(found).length < 12) throw new Error(`only ${Object.keys(found).length} of 12 objectives found by search`);
  });
}
