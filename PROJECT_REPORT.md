# Tech News Search Engine: Project Report

## Executive Summary

This is an in-memory, command-line search engine for a big pile of tech news articles. It loads the articles from a CSV or JSON file, and then you can search by keyword, get autocomplete suggestions, browse articles by date, look one up by ID, and see which topics were trending in a given month. You can use it two ways: Interactive Mode walks you through an 8-option menu and asks for each input, while Command Mode lets you type commands directly (`search`, `autocomplete`, `topics`, `trends`, `articles`, `article`, `stats`, `help`, `menu`).

This is a three-tier app (presentation, processor, data management) with a shared `Article` class and a logger that every tier can use. The tiers only talk to each other through small interfaces, and `Main` creates everything and hands it down. Two design choices get extra attention in this report: a Singleton file logger that records what the program does, and a small min-heap that finds the top 10 trending words for a month.

## Part 1: Usage Instructions

### Compilation

The project is a Maven project and needs JDK 25 or higher. 

**Before you start**

1. Check that Java and Maven are installed:

   ```bash
   java -version     # should say 25 or higher
   mvn -version      # also shows which Java Maven is using
   ```

2. Make sure Maven is using JDK 25. If `mvn -version` shows a different Java (for example a newer JDK that Maven picked up by default), the test coverage plugin (JaCoCo) can fail with an "Unsupported class file major version" error. To fix it, point `JAVA_HOME` at JDK 25 first:

   ```bash
   # macOS
   export JAVA_HOME=$(/usr/libexec/java_home -v 25)
   # Linux
   export JAVA_HOME=/path/to/jdk-25
   # Windows (Powershell)
   Replace example path if JDK is installed elsewhere and update path so terminal uses the specific version of java:
   $env:JAVA_HOME = "C:\Program Files\Java\jdk-25.0.4.1"
   $env:Path = "$env:JAVA_HOME\bin;$env:Path"
   ```

**Steps**

1. Open a terminal and go to the project root, the folder that contains `pom.xml`:

   ```bash
   cd CIT5940-Group-Project
   ```

2. Compile the code. The first run downloads the dependencies (Jackson for JSON and OpenCSV for CSV), so it needs an internet connection and may take a minute:

   ```bash
   mvn clean compile
   ```

   The compiled classes end up in `target/classes`. You should see `BUILD SUCCESS` at the end.

3. (Optional) Run the unit tests:

   ```bash
   mvn test
   ```

### Execution

1. Open a terminal in the project root. This is the folder containing pom.xml. If you folklowed the compilation steps above, stay in the same folder

2. Make sure the files for input are available. The stop-word file needs to be at data/stop_words.txt. For testing, you can use the samepl CSV oir JSON in the data folder, or provide a path to the full dataset

3. Run our application: After you compile, use the following commands. The commands work in Windows PowerSHell, macOS terminal, and linux terminal.

	3.1. Run with the default files:
		mvn exec:java "-Dexec.mainClass=edu.upenn.cit5940.Main"
		
		with no arguments, the application will default to reading data/articles.csv and writes logs to techn_news_search.log. Make sure that the default file exists at that location
		
	3.2. Run with sample CSV:
		mvn exec:java "-Dexec.mainClass=edu.upenn.cit5940.Main" "-Dexec.args=data/articles_small.csv"
		
	3.3. Run with sample JSON:
		mvn exec:java "-Dexec.mainClass=edu.upenn.cit5940.Main" "-Dexec.args=data/articles_small.json"
		
	3.4. If you want to specifcy both the data file and the log file:
		mvn exec:java "-Dexec.mainClass=edu.upenn.cit5940.Main" "-Dexec.args=data/articles_small.json logs/json_run.log"
		
		*The first argument is the data file, and the second is log file. 

4. Wait for the application to load. The app chooses parser based on the .csv or .json extension, loads the articles, and builds the index. It will then display the loaded article count and our main menu.

	4.1. Duplicate article IDs are skipped, keeping the first valid article
	
	4.2. Records with missing required fields or dates that are invalid are skipped and logged
	
	4.3 If the data cannot be read or if the stop word cannot be read, then our application will display an error and stops before opening the menu
	
5. Choose a mode.

	5.1. Enter 1 for interactive mode. it will walk through the options and ask for inputs.
	
	5.2. Enter 2 for command mode, where commands can be directly typed in after the prompt.
	
	5.3. Enter 3 for help and documentation
	
	5.4. Sample commands for searching:
		1. search chip shortage
		2. stats
		3. topics 2023-04
		
		**Our dates use YYYY-MM-DD formatting, and periods of months use YYYY-MM. You can enter help in command mode for a list of commands
		
6. Exiting the application.
	
	6.1 Enter menu in command mode, or choose option 8 in interactive mode to get back to the main menu. You can then type 4 from the main menu to exit the application.
	

....

## Part 2: System Design

### System Architecture

We split the program into three tiers, plus two shared packages that any tier can use.

```
+----------------------------------------------------------+
|  Presentation tier   edu.upenn.cit5940.ui                |
|  ConsoleUI: menus, prompts, printing                     |
+--------------------------+-------------------------------+
                           | calls
+--------------------------v-------------------------------+
|  Processor tier      edu.upenn.cit5940.processor         |
|  SearchEngineService, InputValidator,                    |
|  InvalidInputException, TopicCount, DatabaseStats        |
+--------------------------+-------------------------------+
                           | calls (through ArticleRepository)
+--------------------------v-------------------------------+
|  Data management     edu.upenn.cit5940.datamanagement    |
|  ArticleRepository, parsers, loader, indexes, stop words |
+----------------------------------------------------------+
Shared by all tiers:  common.dto (Article)   logging (AppLogger)
```

| Tier / package | What it's responsible for |
|---|---|
| `ui` (presentation) | Everything the user sees and types: the startup messages, main menu, Interactive Mode, Command Mode, help, and the exit messages. It prints results and error messages, but it doesn't do any searching itself and never touches the data tier. Input and output streams are passed into its constructor, which is what lets us test it with scripted input. |
| `processor` (application logic) | This holds the logic of the services. `SearchEngineService` is the one class the UI talks to. It handles keyword search, autocomplete (max 10 suggestions), articles by date range, article by ID, top topics, trends and stats. `InputValidator` checks dates (`YYYY-MM-DD`) and periods (`YYYY-MM`) and throws an `InvalidInputException` with a message the user can read. |
| `datamanagement` (data) | Reads the CSV or JSON file, drops duplicate IDs, and keeps the articles and indexes in memory. The processor only sees it through the `ArticleRepository` interface, which spells out the rules every implementation has to follow (case-insensitive lookups, never return null, no input validation). |
| `common.dto` | The plain `Article` class that gets passed between tiers. |
| `logging` | `AppLogger`, our Singleton logger (see Design Patterns). |
| `Main` | Not really a tier. It's where everything gets wired together: it reads the command-line arguments, sets up the logger, creates the repository, gives it to `SearchEngineService`, and gives that to `ConsoleUI`. |

Dependency points down. The UI calls the processor, and the processor calls the data tier. The UI never imports a data-tier class, and the processor never imports anything from the UI. The processor also depends on the `ArticleRepository` interface instead of a concrete class, so we can swap the data tier out (our tests use a small in-memory stub) without touching the processor or the UI.

**Dependency injection.** `Main` builds each object and passes it to the constructor of the one above:

```java
ArticleRepository repository = /* data tier, created in Main */;
SearchEngineService service = new SearchEngineService(repository);
ConsoleUI ui = new ConsoleUI(service, System.in, System.out);
```

Each tier can be tested on its own. The UI tests type scripted input into `ConsoleUI` and check what it prints. Bad input also stays easy to handle: validation problems come up from the processor as an `InvalidInputException`, so the UI just prints the message and shows the prompt again instead of crashing.

### Data Structures & Refactoring

#### Heap for top trending topics

The `topics <period>` command shows the 10 most common words in a month. The repository gives back a map of word to count for that month, and `SearchEngineService.getTopTopics` picks the top 10 using a min-heap (`java.util.PriorityQueue`) that never holds more than 10 entries.


**How it works.** We order the heap so the root is always the weakest word we're currently holding: the lowest count, and if counts are tied, the one that comes later in the alphabet. Every word gets added, and whenever the heap grows past 10, we remove the root. After one pass over the map, the heap holds exactly the 10 best words. We then pull them out (weakest first) and reverse the list, so the output is highest count first, with ties in alphabetical order.

**Why a heap.** If a month has n different words, sorting them all costs O(n log n). The size-limited heap costs O(n log k) where k is 10, so each word only needs a few comparisons, and we only keep 10 entries in memory instead of a sorted copy of everything. A month of tech news can easily have thousands of different words, and we only want 10 of them, so that's a good fit. The explicit tie-break also means the output is always the same for the same data, including which word makes the list when several are tied for 10th place.

### HashMap Inverted Index

We changed the HW6 Inverted index from a Binary Search Tree to a Hashmap<String, List<Article>>. Each word maps to the articles containing it. 


**How it works.** We combine each articles title and body, convert its text to lowercase, and split it into words. We exclude stop words and any single-character tokens. Each article is added only once per word and for multiple search words, we keep article containing all of them and return the results in order

**Why a HashMap.** HashMap provides on average O(1) lookup for a words article list. A BST lookup depends on its height and takes O(n) when not balanced. The HashMap makes finding each words list faster on average.

### Trie for autocomplete

The autocomplete command uses the HW8 Trie implementation in CUstomTrie, storing words from article titles and bodies.


**How it works.** Each node stores child characters and will mark it if the complete word ends there. We visit the next letters alphabetically and stop once we reach the requested limit, up to 10 suggestions.

**Why a trie.** We use a trie because it allows us to go straight to the prefix instead of having to check every word


### TreeMap for article dates

ArticleDateIndex uses a TreeMap<LocalDate, List<Article>> for the articles command. Each date holds a list of articles published that day.


**How it works.** We add articles under the date they were published during loading. FOr a specific range of dates being requested, we use an inclusive subMap that selects the tdates between the two endpoints. The articles are returned oldest first.

**Why a TreeMap.** The dates are already sorted, so it made it really easy to select a range of them with a TreeMap. It also means we dont have to scan every article every time a date range is entered.

### Monthly word counts and trends.

MonthlyWordCounter stores a TreeMap<YearMonth, Map<String, Integer>>. Each month has a map showing how many times each word appeared.


**How it works.** We count words from the titles and bodies while its loading, skipping any single character tokens or stop words. For trends, we look for the requested word in every month given in the range and any months with no matches get a count of zero.

**Why a TreeeMap and SavedCounts.** When we count during loading, it allos us to not have to read through text for every request. Additionally, the TreeMap lets us store months in order, making it nice and simple when we want to return tred results because they will appear chronologically.

### HashMap for article ID's

ArticleDataRepository uses a HashMap<String, Article> to find an article by its ID.


**How it works.** in our HashMap, the ID is the key, and the article is the value. If an ID appears more than once, we keep the first article and any later copies are left out.

**Why a HashMap.** When using the HashMap, looking up an ID only takes O(1) time on average so we dont need to search trhough full article list. We also save our program from adding extra search results or word counts by leaving out the duplicate IDs.



...

### Design Patterns

#### Singleton: `AppLogger`

The project requires a thorough log that's written to a file and usable from every tier. `AppLogger` is a Singleton, so the whole program shares a single logger and a single open log file.

```java
public final class AppLogger {
    private static AppLogger instance;
    private static String configuredPath = DEFAULT_LOG_FILE;

    private AppLogger(String path) { /* opens the file */ }

    public static synchronized void init(String path) { /* sets the path */ }

    public static synchronized AppLogger getInstance() {
        if (instance == null) {
            instance = new AppLogger(configuredPath);
        }
        return instance;
    }
}
```

**Why a Singleton makes sense here.**
- *There's only one file to write to.* If two logger objects had their own writers on the same file, their lines could get mixed up or overwrite each other. One instance means one writer.
- *Every tier needs to log.* The assignment lets the logger be shared across all tiers without breaking the dependency rules. With `AppLogger.getInstance()` we don't have to add a logger parameter to every constructor.
- *It only needs to be set up once.* `Main` calls `AppLogger.init(logPath)` first thing, using the second command-line argument (default `tech_news_search.log`). The logger itself isn't created until the first `getInstance()` call.

**How we implemented it.**
- The constructor is private and the class is `final`, so nobody else can create or extend it.
- Output only goes to the file, never to `System.out` or `System.err`, so log lines can't get mixed into the menus. If the file can't be opened or written, the logger quietly gives up instead of crashing the program.
- Each line has a timestamp, a level and a message, like `[2026-11-20 14:21:55] WARN  Invalid menu choice: 9`. The levels are INFO, WARN and ERROR.
- We log startup, data loading, every menu choice, every command and search query (with how many results came back), validation failures, and exit.

### Strategy: CSV and JSON parsing

We implemented the strategy pattern for reading article files. CSV and JSON require different parsing code, but in both cases we needed to give the loader a list of Article objects.

**How it works.** ArticleParser defines our parse method. CsvArticleParser implements it with OpenCSV, while JsonArticleParser implements it with Jackson. ArticleLoader checks the file extension and chooses which parser to use:

```java
ArticleParser parser;

	if (filePath.toLowerCase().endsWith(".csv")) {
    	parser = new CsvArticleParser();
	} else if (filePath.toLowerCase().endsWith(".json")) {
    	parser = new JsonArticleParser();
	} else {
    	throw new IllegalArgumentException("File must be CSV or JSON");
	}

List<Article> articles = parser.parse(filePath);
```

After this, the loader wil handle the returned articles the same, removing duplicate IDs. 

**Why Strategy.** The file-reading step changes depending on whether we are working with CSV or JSON, while the rest of our loading process stays the same. By keeping each parser with the same intefrace, we can cahnge the parsing code without changing things like the search service, UI< or our overall repository. Additionally, if we added another format in the future, we could write another implementation of our parser and add it to the loaders section

...

### Challenges Faced (Optional)

Not written yet.
