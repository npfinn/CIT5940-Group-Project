package edu.upenn.cit5940.datamanagement;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MappingIterator;
import com.fasterxml.jackson.databind.ObjectMapper;

import edu.upenn.cit5940.common.dto.Article;
import edu.upenn.cit5940.logging.AppLogger;

/**
 * Strategy for reading articles from JSON. Accepted layouts:
 *   - a root array of article objects:            [ {...}, {...} ]
 *   - a wrapper object holding that array:        {"articles": [ ... ]}  (or "data", "results", ...)
 *   - one article object per line (NDJSON), or a single article object
 * Keys are matched case-insensitively and a few common aliases are accepted.
 * Essential fields are the article ID, title and date (spec: "missing an essential field
 * (e.g., article ID, title)"); body, url and source are optional and default to "".
 */
public class JsonArticleParser implements ArticleParser {
	
	//accepted names for each field, lower case
	private static final String[] ID_KEYS = {"uri", "id", "articleid", "article_id"};
	private static final String[] DATE_KEYS = {"date", "datetime", "publishedat", "published_date", "published", "datetimepub"};
	private static final String[] TITLE_KEYS = {"title"};
	private static final String[] BODY_KEYS = {"body", "content", "text"};
	private static final String[] URL_KEYS = {"url", "link"};
	private static final String[] SOURCE_KEYS = {"source"};
	
	//wrapper keys we prefer when the root is an object that holds the article array
	private static final String[] WRAPPER_KEYS = {"articles", "data", "results", "items", "records"};
	
	//yyyy-MM-dd at the start, optionally followed by a time ("T..." or " ...")
	private static final Pattern DATE_PREFIX = Pattern.compile("\\d{4}-\\d{2}-\\d{2}([T ].*)?");
	
	@Override
	public List<Article> parse(String filePath) throws IOException {
		
		List<Article> articles = new ArrayList<>();
		ObjectMapper mapper = new ObjectMapper();
		int[] recordNumber = {0};
		boolean sawValue = false;
		
		try (JsonParser parser = mapper.getFactory().createParser(new File(filePath))) {
			JsonToken first = parser.nextToken();
			if (first == JsonToken.START_ARRAY) {
				//root array: stream one element at a time, so a file that breaks part way
				//through still keeps every record before the break
				sawValue = true;
				JsonToken token;
				while ((token = parser.nextToken()) != JsonToken.END_ARRAY && token != null) {
					JsonNode record = parser.readValueAsTree();
					recordNumber[0]++;
					addRecord(record, recordNumber[0], filePath, articles);
				}
			} else if (first != null) {
				//root object(s): a wrapper, a single article, or NDJSON (one object per line).
				//readValues keeps reading root-level values until the end of the file.
				try (MappingIterator<JsonNode> roots = mapper.readerFor(JsonNode.class).readValues(parser)) {
					while (roots.hasNextValue()) {
						JsonNode root = roots.nextValue();
						sawValue = true;
						for (JsonNode record : recordsIn(root, filePath)) {
							recordNumber[0]++;
							addRecord(record, recordNumber[0], filePath, articles);
						}
					}
				} catch (RuntimeException e) {
					//MappingIterator reports syntax errors as unchecked exceptions
					if (e.getCause() instanceof JsonProcessingException jpe) throw jpe;
					throw e;
				}
			}
		} catch (JsonProcessingException e) {
			//broken JSON: keep what we already loaded (if anything), otherwise report the file as unreadable
			if (articles.isEmpty()) {
				throw new IOException("Malformed JSON in " + filePath + ": " + e.getOriginalMessage(), e);
			}
			AppLogger.getInstance().warn("Stopped reading " + filePath + " after record " + recordNumber[0]
					+ ": malformed JSON (" + e.getOriginalMessage() + "). Kept " + articles.size() + " articles");
		}
		
		if (!sawValue) {
			throw new IOException("JSON file is empty: " + filePath);
		}
		AppLogger.getInstance().info("JSON parser read " + recordNumber[0] + " records from " + filePath
				+ ", kept " + articles.size());
		return articles;
	}
	
	//Works out which nodes are the article records inside one root-level value
	private static List<JsonNode> recordsIn(JsonNode root, String filePath) throws IOException {
		List<JsonNode> records = new ArrayList<>();
		if (root.isArray()) {
			root.forEach(records::add);
		} else if (root.isObject()) {
			if (looksLikeArticle(root)) {
				records.add(root); //NDJSON line or a single article
			} else {
				JsonNode array = findArticleArray(root);
				if (array == null) {
					throw new IOException("No array of article objects found in " + filePath);
				}
				array.forEach(records::add);
			}
		} else {
			records.add(root); //a bare value: addRecord logs it as "not an object"
		}
		return records;
	}
	
	//An object is an article if it has an id or a title key itself
	private static boolean looksLikeArticle(JsonNode node) {
		Map<String, JsonNode> fields = lowerCaseFields(node);
		for (String k : ID_KEYS) if (fields.containsKey(k)) return true;
		for (String k : TITLE_KEYS) if (fields.containsKey(k)) return true;
		return false;
	}
	
	//Finds the article array in a wrapper object: an array whose elements are objects.
	//Preferred wrapper keys are tried first, then any other key; nested wrapper objects
	//(e.g. {"articles": {"results": [...]}}) are followed. Arrays inside articles are never searched.
	private static JsonNode findArticleArray(JsonNode wrapper) {
		Map<String, JsonNode> fields = lowerCaseFields(wrapper);
		List<JsonNode> candidates = new ArrayList<>();
		for (String key : WRAPPER_KEYS) {
			if (fields.containsKey(key)) candidates.add(fields.get(key));
		}
		candidates.addAll(fields.values());
		
		for (JsonNode child : candidates) {
			if (isArrayOfObjects(child)) return child;
		}
		for (JsonNode child : candidates) {
			if (child.isObject() && !looksLikeArticle(child)) {
				JsonNode found = findArticleArray(child);
				if (found != null) return found;
			}
		}
		return null;
	}
	
	private static boolean isArrayOfObjects(JsonNode node) {
		if (!node.isArray()) return false;
		for (JsonNode e : node) {
			if (e.isObject()) return true;
		}
		return false;
	}
	
	//Checks one JSON record and adds it to the list if it is valid; otherwise logs why it was skipped.
	//Any unexpected problem with a single record is caught here so it can never abort the whole load.
	private static void addRecord(JsonNode node, int recordNumber, String filePath, List<Article> articles) {
		try {
			checkAndAdd(node, recordNumber, filePath, articles);
		} catch (RuntimeException e) {
			AppLogger.getInstance().warn("Skipping JSON record " + recordNumber + " in " + filePath + ": " + e);
		}
	}
	
	private static void checkAndAdd(JsonNode node, int recordNumber, String filePath, List<Article> articles) {
		
		//something other than an object: skip it and keep going
		if (node == null || !node.isObject()) {
			AppLogger.getInstance().warn("Skipping JSON record " + recordNumber + " in " + filePath + ": not an object");
			return;
		}
		
		Map<String, JsonNode> fields = lowerCaseFields(node);
		String id = text(fields, ID_KEYS);
		String dateText = text(fields, DATE_KEYS);
		String title = text(fields, TITLE_KEYS);
		
		//essential fields: skip the record and say which one is missing
		String missing = isBlank(id) ? "article ID" : isBlank(title) ? "title" : isBlank(dateText) ? "date" : null;
		if (missing != null) {
			AppLogger.getInstance().warn("Skipping JSON record " + recordNumber + " (id " + id + ") in "
					+ filePath + ": missing or blank " + missing);
			return;
		}
		
		LocalDate date = parseDate(dateText);
		if (date == null) {
			AppLogger.getInstance().warn("Skipping JSON record " + recordNumber + " (id " + id + ") in "
					+ filePath + ": invalid date " + dateText);
			return;
		}
		
		//optional fields default to ""
		String body = orEmpty(text(fields, BODY_KEYS));
		String url = orEmpty(text(fields, URL_KEYS));
		String source = orEmpty(sourceText(fields.get("source")));
		
		articles.add(new Article(id, date, title, body, url, source));
	}
	
	//Accepts yyyy-MM-dd and ISO date-times such as 2022-07-08T21:13:00Z, 2022-07-08T21:13:00.123+02:00
	//or 2022-07-08 21:13:00; only the calendar date is kept. Impossible dates (2023-02-30) are rejected.
	private static LocalDate parseDate(String text) {
		String t = text.trim();
		if (!DATE_PREFIX.matcher(t).matches()) {
			return null;
		}
		try {
			return LocalDate.parse(t.substring(0, 10));
		} catch (DateTimeParseException e) {
			return null;
		}
	}
	
	//field name (lower case) -> value, so key matching is case-insensitive
	private static Map<String, JsonNode> lowerCaseFields(JsonNode node) {
		Map<String, JsonNode> map = new HashMap<>();
		for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
			Map.Entry<String, JsonNode> e = it.next();
			map.putIfAbsent(e.getKey().toLowerCase(Locale.ROOT), e.getValue());
		}
		return map;
	}
	
	//text of the first alias that has a non-blank value
	private static String text(Map<String, JsonNode> fields, String[] keys) {
		for (String key : keys) {
			String value = asText(fields.get(key));
			if (!isBlank(value)) {
				return value;
			}
		}
		return null;
	}
	
	//a source may be a plain string or an object like {"uri": "x.com", "title": "X"}
	private static String sourceText(JsonNode node) {
		if (node != null && node.isObject()) {
			Map<String, JsonNode> f = lowerCaseFields(node);
			String name = text(f, new String[] {"title", "name", "uri"});
			if (name != null) return name;
		}
		return asText(node);
	}
	
	//plain values as text (numbers included), objects/arrays as their JSON, null as null
	private static String asText(JsonNode node) {
		if (node == null || node.isNull() || node.isMissingNode()) {
			return null;
		}
		return node.isValueNode() ? node.asText() : node.toString();
	}
	
	private static String orEmpty(String s) {
		return s == null ? "" : s;
	}
	
	private static boolean isBlank(String s) {
		return s == null || s.isBlank();
	}
	
	//Quick test for our JSON parser.
    //Can remove this once we have JUnit tests.
    public static void main(String[] args) throws IOException {

        JsonArticleParser parser = new JsonArticleParser();

        //Read our sample JSON file.
        List<Article> articles = parser.parse("data/articles_small.json");

        //Check how many articles were loaded.
        System.out.println("Total articles: " + articles.size());

        //Check the first article.
        if (!articles.isEmpty()) {
            Article first = articles.get(0);

            System.out.println("First ID: " + first.getId());
            System.out.println("First date: " + first.getDate());
            System.out.println("First title: " + first.getTitle());
        }
        //Read the same articles from the CSV file.
        CsvArticleParser csvParser = new CsvArticleParser();
        List<Article> csvArticles = csvParser.parse("data/articles_small.csv");

        //Make sure both files gave us the same articles.
        boolean sameArticles = articles.size() == csvArticles.size();

        if (sameArticles) {
            for (int i = 0; i < articles.size(); i++) {
                Article jsonArticle = articles.get(i);
                Article csvArticle = csvArticles.get(i);

                if (!jsonArticle.getId().equals(csvArticle.getId())
                        || !jsonArticle.getDate().equals(csvArticle.getDate())
                        || !jsonArticle.getTitle().equals(csvArticle.getTitle())
                        || !jsonArticle.getBody().equals(csvArticle.getBody())
                        || !jsonArticle.getUrl().equals(csvArticle.getUrl())
                        || !jsonArticle.getSource().equals(csvArticle.getSource())) {
                    sameArticles = false;
                    break;
                }
            }
        }

        System.out.println("CSV and JSON match: " + sameArticles);
    }
}
			
			
	