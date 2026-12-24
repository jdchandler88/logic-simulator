package project;

import com.darchan.lesson.Catalog;
import com.darchan.lesson.InvalidLessonException;
import com.darchan.lesson.Lesson;
import com.darchan.lesson.LessonFormatException;
import com.darchan.lesson.LessonReader;
import com.darchan.lesson.LessonValidator;
import com.darchan.lesson.ResolvedLesson;
import com.darchan.lesson.check.CheckOptions;
import com.darchan.lesson.check.CheckReport;
import com.darchan.lesson.check.CheckResult;
import com.darchan.lesson.check.CheckResultWriter;
import com.darchan.lesson.check.LessonChecker;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The {@code check} command of {@link App}: {@code check LESSON.json SOLUTION.json [--json]} checks a solution (a
 * netlist document) against a lesson ({@code docs/LESSON_FORMAT.md}) and prints the feedback as text, or as the JSON
 * result with {@code --json}. Exit code {@value App#OK} if the solution passes, {@value App#FAILED} if it does not
 * (including a solution file that is not a netlist), {@value App#USAGE} for a bad command line, a file that cannot be
 * read, or a lesson that is malformed or has authoring mistakes. Earlier lessons a lesson refers to are looked up
 * next to it ({@code ID.json}), then among the built-in lessons; netlist libraries among the built-in ones.
 */
final class CheckCommand {

    static final String USAGE = "usage: check LESSON.json SOLUTION.json [--json]";

    private CheckCommand() {
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        boolean json = false;
        Path lessonFile = null;
        Path solutionFile = null;
        for (int i = 1; i < args.length; i++) {
            if (args[i].equals("--json")) {
                json = true;
            } else if (args[i].startsWith("--")) {
                throw new App.UsageException("unknown option " + args[i] + " for check\n" + USAGE);
            } else if (lessonFile == null) {
                lessonFile = Path.of(args[i]);
            } else if (solutionFile == null) {
                solutionFile = Path.of(args[i]);
            } else {
                throw new App.UsageException("check takes two files, a lesson and a solution\n" + USAGE);
            }
        }
        if (solutionFile == null) {
            throw new App.UsageException("check needs a lesson file and a solution file\n" + USAGE);
        }
        ResolvedLesson lesson;
        String solution;
        try {
            Lesson l = LessonReader.read(Files.readString(lessonFile, StandardCharsets.UTF_8));
            Path dir = lessonFile.toAbsolutePath().getParent();
            lesson = LessonValidator.resolve(l, Catalog.directory(dir));
            solution = Files.readString(solutionFile, StandardCharsets.UTF_8);
        } catch (IOException e) {
            err.println("error: cannot read " + e.getMessage());
            return App.USAGE;
        } catch (LessonFormatException e) {
            err.println("error: " + lessonFile + " is not a usable lesson: " + e.getMessage());
            return App.USAGE;
        } catch (InvalidLessonException e) {
            err.println("error: " + e.getMessage());
            return App.USAGE;
        }
        CheckResult result = LessonChecker.check(lesson, solution, CheckOptions.DEFAULT);
        out.print(json ? CheckResultWriter.write(result) : CheckReport.format(result));
        return result.passed() ? App.OK : App.FAILED;
    }
}
