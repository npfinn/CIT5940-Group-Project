package edu.upenn.cit5940.datamanagement;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.TreeNode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;


import java.util.HashMap; //Hashmap to hold article fields
import java.util.Map;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import edu.upenn.cit5940.common.dto.Article;

import edu.upenn.cit5940.logging.AppLogger;

public class JsonArticleParser implements ArticleParser {
	
	@Override
	public List<Article> parse(String filePath) throws IOException{
		
		//Store articles from JSON
		List<Article> articles = new ArrayList<>();
		
		//Open JSON with Jackson. The ObjectMapper lets us read each article as a tree,
		//so nested values (for example a "source" object) are not lost.
		JsonFactory factory = new ObjectMapper().getFactory();
		
		try (JsonParser parser = factory.createParser(new File(filePath))){
			
			JsonToken first = parser.nextToken();
			
			if (first == JsonToken.START_OBJECT) {
				//some files wrap the list in an object, e.g. {"articles": [...]}:
				//find the first array inside it and read that
				JsonNode records = findArray(parser.readValueAsTree());
				if (records == null) {
					throw new IOException("JSON file must contain an array of articles");
				}
				int recordNumber = 0;
				for (JsonNode node : records) {
					recordNumber++;
					addRecord(node, recordNumber, filePath, articles);
				}
				return articles;
			}
			
			//otherwise the file should start with an array
			if (first != JsonToken.START_ARRAY) {
				throw new IOException("JSON file must contain an array");
			}
			
			int recordNumber = 0;
			
			try {
				//read one article (array element) at a time
				JsonToken token;
				while ((token = parser.nextToken()) != JsonToken.END_ARRAY && token != null) {
					recordNumber++;
					JsonNode node = parser.readValueAsTree();
					addRecord(node, recordNumber, filePath, articles);
				}
			} catch (IOException e) {
				//broken JSON part way through: keep what we already loaded (if anything)
				if (articles.isEmpty()) {
					throw e;
				}
				AppLogger.getInstance().warn("Stopped reading " + filePath + " at record " + recordNumber
						+ ": malformed JSON (" + e.getMessage() + "). Kept " + articles.size() + " articles");
			}
			
			return articles;
		} catch (JsonProcessingException e) {
			throw new IOException("Malformed JSON in " + filePath + ": " + e.getOriginalMessage(), e);
		}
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
		
		//something other than an object in the array: skip it and keep going
		if (node == null || !node.isObject()) {
			AppLogger.getInstance().warn("Skipping JSON record " + recordNumber + " in " + filePath + ": not an object");
			return;
		}
		
		//get the fields we need from each article ("id"/"dateTime" are accepted as alternatives)
		String id = field(node, "uri", "id");
		String dateText = field(node, "date", "dateTime");
		String title = field(node, "title");
		String body = field(node, "body");
		String url = field(node, "url");
		String source = field(node, "source");
		
		//Skip the record if any required field is missing or blank
		//(same rule as the CSV parser)
		if (isBlank(id) || isBlank(dateText) || isBlank(title) || isBlank(body)
				|| isBlank(url) || isBlank(source)) {
			AppLogger.getInstance().warn("Skipping JSON record " + recordNumber + " (id " + id + ") in "
					+ filePath + ": required field is missing or blank");
			return;
		}
		
		//convert date into localdate format
		LocalDate date = parseDate(dateText);
		if (date == null) {
			//Log the bad date before moving to the next article
			AppLogger.getInstance().warn("Skipping JSON article " + id + " in " + filePath + ": invalid date " + dateText);
			return;
		}
		
		articles.add(new Article(id, date, title, body, url, source));
	}
	
	//Accepts "2022-07-08" and date-times like "2022-07-08T21:13:00Z" or "2022-07-08 21:13:00"
	private static LocalDate parseDate(String text) {
		String t = text.trim();
		if (t.length() > 10 && (t.charAt(10) == 'T' || t.charAt(10) == ' ')) {
			t = t.substring(0, 10);
		}
		try {
			return LocalDate.parse(t);
		} catch (DateTimeParseException e) {
			return null;
		}
	}
	
	//Returns the text of the first of the given field names that is present
	private static String field(JsonNode node, String... names) {
		for (String name : names) {
			String value = asText(node.get(name));
			if (value != null) {
				return value;
			}
		}
		return null;
	}
	
	//Depth-first search for the first array inside a wrapper object
	private static JsonNode findArray(TreeNode root) {
		if (!(root instanceof JsonNode node)) {
			return null;
		}
		if (node.isArray()) {
			return node;
		}
		for (JsonNode child : node) {
			if (child.isContainerNode()) {
				JsonNode found = findArray(child);
				if (found != null) {
					return found;
				}
			}
		}
		return null;
	}
	
	//Turns a JSON value into text: plain values as-is, objects/arrays as their JSON, null as null
	private static String asText(TreeNode node) {
		if (node == null || node instanceof JsonNode n && n.isNull()) {
			return null;
		}
		if (node instanceof JsonNode n && n.isValueNode()) {
			return n.asText();
		}
		return node.toString();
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
			
			
	