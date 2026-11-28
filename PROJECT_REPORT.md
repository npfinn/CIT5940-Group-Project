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

Compile first (see Compilation above). The program reads two optional arguments, so it can be started with none, one or two.

#### Command-line arguments

| Position | Argument | Meaning |
|---|---|---|
| 1st (optional) | data file | Path to the articles file. The format is picked from the file extension: `.csv` for CSV and `.json` for JSON. |
| 2nd (optional) | log file | Path to the file the log is written to. Missing folders are created. |

The log file is opened in append mode, so running the program again adds to the same file instead of replacing it. All logging goes to this file and nothing is logged to the console.

#### Default behavior

| If you don't give... | The program uses... |
|---|---|
| the data file | `data/articles.csv` |
| the log file | `tech_news_search.log` in the folder you ran the program from |

The stop-word list is always read from `stop_words.txt` (in the `data` folder), using a relative path.

#### Example commands

All commands are run from the project root. The first one uses both defaults, the second picks a data file, and the third picks both files.

**With Maven (`exec:java`):**

```bash
mvn exec:java -Dexec.mainClass="edu.upenn.cit5940.Main"
mvn exec:java -Dexec.mainClass="edu.upenn.cit5940.Main" -Dexec.args="data/articles_small.json"
mvn exec:java -Dexec.mainClass="edu.upenn.cit5940.Main" -Dexec.args="data/articles_small.csv logs/my_run.log"
```

**With plain `java`:** this puts our compiled classes and the libraries (Jackson, OpenCSV) on the classpath. Write the classpath once, then reuse it:

```bash
CP="target/classes:$(mvn dependency:build-classpath -q -Dmdep.outputFile=/dev/stdout)"

java -cp "$CP" edu.upenn.cit5940.Main
java -cp "$CP" edu.upenn.cit5940.Main data/articles_small.json
java -cp "$CP" edu.upenn.cit5940.Main data/articles_small.csv logs/my_run.log
```

**Using the program.** After the startup messages you get the main menu: type `1` for Interactive Mode, `2` for Command Mode, `3` for help, or `4` to exit. In Command Mode, type `help` to list the commands and `menu` to go back. To see what happened during a run, open the log file, for example `cat logs/my_run.log`.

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


#### HashMap inverted index (refactored from BST)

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


#### Strategy: CSV and JSON parsers
