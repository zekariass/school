package com.nemaz.school.curriculum;

import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The CSV import of a version (M16b): a dry run writes nothing, a commit writes everything or, when one row has a problem,
 * nothing; the same file twice changes nothing; a changed row updates that row; only a draft takes an import; nothing is seeded
 * (the files here are small invented ones).
 */
@IntegrationTest
class CurriculumImportApiTest extends CurriculumApiSupport {

	/** Same reason as in the editor tests: keep the systems made here out of the school's list of systems it may choose from. */
	@AfterEach
	void switchOffTheSystemsThisTestMade() {
		this.jdbc.update("update education_systems set is_active = false where name = 'Import system'");
	}


	private static final String HEADER = "type,code,parent_code,subject_code,level_code,sequence,label_en,label_am,objective_type,standard_reference,age_min,age_max\n";

	private static final String FILE = HEADER + """
			LEVEL,G1,,,,1,Grade one,ደረጃ አንድ,,,6,7
			LEVEL,G2,,,,2,Grade two,,,,7,8
			SUBJECT,MATH,,,,,Mathematics,ሂሳብ,,,,
			SUBJECT,LANG,,,,,Language,,,,,
			TOPIC,NUM,,MATH,G1,1,Numbers,,,,,
			TOPIC,NUM.COUNT,NUM,MATH,G1,1,Counting,,,,,
			TOPIC,WORDS,,LANG,G2,1,Words,,,,,
			OBJECTIVE,MATH.G1.1,NUM.COUNT,,,1,Count to ten,,OBJECTIVE,REF-1,,
			OBJECTIVE,MATH.G1.2,NUM.COUNT,,,2,Count to one hundred,,COMPETENCY,,,
			OBJECTIVE,LANG.G2.1,WORDS,,,,Read a short word,,,,,
			""";

	private UUID draft() throws Exception {
		UUID system = UUID.fromString(post(PLATFORM + "/systems", admin(), Map.of("code", "IMP_" + System.nanoTime(), "name", "Import system")).id());
		return UUID.fromString(post(PLATFORM + "/versions", admin(), Map.of("educationSystemId", system, "name", "Imported", "versionLabel", "i1",
				"effectiveFrom", "2026-01-01")).id());
	}

	private int count(String table, UUID version) {
		return this.jdbc.queryForObject("select count(*) from " + table + " where curriculum_version_id = ?", Integer.class, version);
	}

	@Test
	void aDryRunReportsWhatACommitWouldDoAndWritesNothing() throws Exception {
		UUID version = draft();
		Call dry = csv(PLATFORM + "/versions/" + version + "/import", admin(), FILE);
		assertThat(dry.status()).as(dry.body().toString()).isEqualTo(200);
		assertThat(dry.body().get("dryRun").asBoolean()).isTrue();
		assertThat(dry.body().get("committed").asBoolean()).isFalse();
		assertThat(dry.body().get("rowCount").asInt()).isEqualTo(10);
		assertThat(dry.body().get("levels").get("created").asInt()).isEqualTo(2);
		assertThat(dry.body().get("topics").get("created").asInt()).isEqualTo(3);
		assertThat(dry.body().get("objectives").get("created").asInt()).isEqualTo(3);
		assertThat(dry.body().get("fileSha256").asString()).hasSize(64);
		assertThat(count("learning_objectives", version)).isZero();
		assertThat(count("academic_levels", version)).isZero();
		assertThat(get(PLATFORM + "/versions/" + version + "/imports", admin()).body().size()).isZero();
	}

	@Test
	void aCommitWritesTheWholeVersionAndRecordsTheFileNotItsText() throws Exception {
		UUID version = draft();
		Call commit = csv(PLATFORM + "/versions/" + version + "/import?dryRun=false", admin(), FILE);
		assertThat(commit.status()).as(commit.body().toString()).isEqualTo(200);
		assertThat(commit.body().get("committed").asBoolean()).isTrue();
		assertThat(count("academic_levels", version)).isEqualTo(2);
		assertThat(count("curriculum_subjects", version)).isEqualTo(2);
		assertThat(count("curriculum_topics", version)).isEqualTo(3);
		assertThat(count("learning_objectives", version)).isEqualTo(3);
		assertThat(this.jdbc.queryForObject("select name_i18n ->> 'am' from curriculum_subjects where curriculum_version_id = ? and code = 'MATH'", String.class,
				version)).isEqualTo("ሂሳብ");
		assertThat(this.jdbc.queryForObject("""
				select p.code from curriculum_topics c join curriculum_topics p on p.id = c.parent_topic_id
				where c.curriculum_version_id = ? and c.code = 'NUM.COUNT'""", String.class, version)).isEqualTo("NUM");
		assertThat(this.jdbc.queryForObject("select sequence from learning_objectives where curriculum_version_id = ? and code = 'LANG.G2.1'", Integer.class,
				version)).as("the default sequence is the position among siblings").isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select objective_type from learning_objectives where curriculum_version_id = ? and code = 'MATH.G1.2'", String.class,
				version)).isEqualTo("COMPETENCY");

		JsonNode runs = get(PLATFORM + "/versions/" + version + "/imports", admin()).body();
		assertThat(runs.size()).isEqualTo(1);
		assertThat(runs.get(0).get("fileSha256").asString()).isEqualTo(commit.body().get("fileSha256").asString());
		assertThat(runs.get(0).get("counts").get("objectives").get("created").asInt()).isEqualTo(3);
		assertThat(this.jdbc.queryForObject("select counts::text from curriculum_import_runs where curriculum_version_id = ?", String.class, version))
			.doesNotContain("Count to ten", "Mathematics");
		String audit = String.join(" ", this.jdbc.queryForList("select metadata::text from audit_logs where action = 'curriculum.import.commit' and target_id = ?",
				String.class, version));
		assertThat(audit).contains(commit.body().get("fileSha256").asString()).doesNotContain("Count to ten", "Mathematics");

		// the imported version can be activated and is then immutable
		assertThat(post(PLATFORM + "/versions/" + version + "/activate", admin(), null).status()).isEqualTo(200);
		assertThat(csv(PLATFORM + "/versions/" + version + "/import?dryRun=false", admin(), FILE).code()).isEqualTo("curriculum.version_not_editable");
	}

	@Test
	void theSameFileAgainChangesNothingAndAChangedRowUpdatesThatRow() throws Exception {
		UUID version = draft();
		csv(PLATFORM + "/versions/" + version + "/import?dryRun=false", admin(), FILE);
		UUID objective = this.jdbc.queryForObject("select id from learning_objectives where curriculum_version_id = ? and code = 'MATH.G1.1'", UUID.class, version);
		int rowVersion = this.jdbc.queryForObject("select version from learning_objectives where id = ?", Integer.class, objective);

		Call again = csv(PLATFORM + "/versions/" + version + "/import?dryRun=false", admin(), FILE);
		assertThat(again.body().get("committed").asBoolean()).isTrue();
		for (String kind : new String[] { "levels", "subjects", "topics", "objectives" }) {
			assertThat(again.body().get(kind).get("created").asInt()).as(kind).isZero();
			assertThat(again.body().get(kind).get("updated").asInt()).as(kind).isZero();
		}
		assertThat(again.body().get("objectives").get("unchanged").asInt()).isEqualTo(3);
		assertThat(count("learning_objectives", version)).isEqualTo(3);
		assertThat(this.jdbc.queryForObject("select version from learning_objectives where id = ?", Integer.class, objective)).as("untouched").isEqualTo(rowVersion);

		String edited = FILE.replace("Count to ten", "Count up to ten").replace("OBJECTIVE,LANG.G2.1,WORDS,,,,Read a short word,,,,,\n",
				"OBJECTIVE,LANG.G2.1,WORDS,,,,Read a short word,,,,,\nOBJECTIVE,LANG.G2.2,WORDS,,,,Spell a short word,,,,,\n");
		Call changed = csv(PLATFORM + "/versions/" + version + "/import?dryRun=false", admin(), edited);
		assertThat(changed.body().get("objectives").get("updated").asInt()).isEqualTo(1);
		assertThat(changed.body().get("objectives").get("created").asInt()).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select description_i18n ->> 'en' from learning_objectives where id = ?", String.class, objective)).isEqualTo("Count up to ten");
		assertThat(this.jdbc.queryForObject("select id from learning_objectives where curriculum_version_id = ? and code = 'MATH.G1.1'", UUID.class, version))
			.as("the row keeps its id").isEqualTo(objective);

		// a file with fewer rows deletes nothing
		String fewer = HEADER + "LEVEL,G1,,,,1,Grade one,ደረጃ አንድ,,,6,7\n";
		csv(PLATFORM + "/versions/" + version + "/import?dryRun=false", admin(), fewer);
		assertThat(count("learning_objectives", version)).isEqualTo(4);
		assertThat(get(PLATFORM + "/versions/" + version + "/imports", admin()).body().size()).isEqualTo(4);
	}

	@Test
	void oneProblemAndNothingIsWrittenEveryProblemIsACodeWithItsLineInTheReadersLanguage() throws Exception {
		UUID version = draft();
		String broken = FILE.replace("TOPIC,WORDS,,LANG,G2,1,Words,,,,,", "TOPIC,WORDS,,GHOST,G2,1,Words,,,,,")
			.replace("OBJECTIVE,MATH.G1.2,NUM.COUNT,,,2,Count to one hundred,,COMPETENCY,,,", "OBJECTIVE,MATH.G1.2,NUM.COUNT,,,two,Count to one hundred,,COMPETENCY,,,");
		Call commit = csv(PLATFORM + "/versions/" + version + "/import?dryRun=false", admin(), broken);
		assertThat(commit.status()).isEqualTo(200);
		assertThat(commit.body().get("committed").asBoolean()).isFalse();
		assertThat(commit.body().get("problemCount").asInt()).isEqualTo(commit.body().get("problems").size());
		assertThat(commit.body().get("problems").get(0).get("code").asString()).isEqualTo("sequence_invalid");
		assertThat(commit.body().get("problems").get(0).get("line").asInt()).isEqualTo(10);
		assertThat(commit.body().get("problems").get(0).get("message").asString()).contains("sequence");
		assertThat(count("learning_objectives", version) + count("academic_levels", version) + count("curriculum_topics", version)).isZero();

		// a reference problem is found in the second step, with the same guarantees
		Call reference = csv(PLATFORM + "/versions/" + version + "/import?dryRun=false", admin(),
				FILE.replace("TOPIC,WORDS,,LANG,G2,1,Words,,,,,", "TOPIC,WORDS,,GHOST,G2,1,Words,,,,,"));
		assertThat(reference.body().get("committed").asBoolean()).isFalse();
		assertThat(reference.body().get("problems").get(0).get("code").asString()).isEqualTo("subject_unknown");
		assertThat(count("curriculum_subjects", version)).isZero();
	}

	@Test
	void theFileItselfIsChecked() throws Exception {
		UUID version = draft();
		String url = PLATFORM + "/versions/" + version + "/import";
		assertThat(csv(url, admin(), "").code()).isEqualTo("curriculum.import_empty");
		assertThat(csv(url, admin(), "type,code\nLEVEL,L1\n").body().get("problems").get(0).get("code").asString()).isEqualTo("label_column_missing");
		assertThat(csv(url, admin(), "type,code,label_xx\nLEVEL,L1,x\n").body().get("problems").get(0).get("code").asString()).isEqualTo("language_unknown");
		assertThat(csv(PLATFORM + "/versions/" + UUID.randomUUID() + "/import", admin(), FILE).status()).isEqualTo(404);
		// more than 200 problems: the first 200 are listed and the total is counted
		StringBuilder many = new StringBuilder("type,code,label_en\n");
		for (int i = 0; i < 250; i++) {
			many.append("WRONG,C").append(i).append(",x\n");
		}
		Call lots = csv(url, admin(), many.toString());
		assertThat(lots.body().get("problemCount").asInt()).isEqualTo(250);
		assertThat(lots.body().get("problems").size()).isEqualTo(200);
		// wrong media type
		assertThat(call(HttpMethod.POST, url, admin(), Map.of("a", 1)).status()).isEqualTo(415);
	}

	@Test
	void anotherVersionsCodesAreNotSeenByTheImport() throws Exception {
		UUID first = draft();
		UUID second = draft();
		csv(PLATFORM + "/versions/" + first + "/import?dryRun=false", admin(), FILE);
		Call other = csv(PLATFORM + "/versions/" + second + "/import?dryRun=false", admin(), FILE);
		assertThat(other.body().get("objectives").get("created").asInt()).as("the same codes in another version are new rows").isEqualTo(3);
		assertThat(count("learning_objectives", first)).isEqualTo(3);
		assertThat(count("learning_objectives", second)).isEqualTo(3);
		assertThat(this.jdbc.queryForObject("select count(distinct id) from learning_objectives where curriculum_version_id in (?, ?)", Integer.class, first, second)).isEqualTo(6);
	}

}
