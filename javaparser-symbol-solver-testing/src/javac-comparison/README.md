# Comparison of the symbol solver with javac

`JavacComparisonTest` runs javac and the symbol solver on the projects listed in
`corpus/projects.tsv`, compares their answers and fails if the solver agrees with javac less than in
`baseline.tsv`.

It is not part of the normal build and the CI does not run it: its sources are added only by the
Maven profile `JavacComparison`, because the API of javac cannot be compiled against Java 8.

## Run

Needs JDK 11 or later, and Maven and git on the path. From the root of the repository:

```sh
mvn -PJavacComparison -pl javaparser-symbol-solver-testing -am test
```

The first run fetches the projects into `corpus/work`, which git ignores.

- `-Dcomparison.only=a,b`: only these projects
- `-Dcomparison.reuse=true`: reuse the answers already in the output directory

## Output

In `javaparser-symbol-solver-testing/target/javac-comparison/`:

- `REPORT.md`: counts by project and by construct, changes against the baseline, and the
  differences grouped by symptom, with examples
- `differences.tsv`: one line per difference, with the location and the two answers
- `summary.tsv`: the counts, in the format of `baseline.tsv`. Copy it over `baseline.tsv` to accept
  the new counts

## What is compared

- the type of every expression and of every type node
- the declaration behind every name
- the method or constructor of every call

Each answer of the solver is one of:

- `ok`: the same as javac
- `wrong`: different from javac
- `unsolved`: `UnsolvedSymbolException`
- `exception`: any other exception
- `n/a`: javac has no answer to compare with

A captured type variable (JLS §5.1.10) is written on both sides as the wildcard it captures. javac
records the type of a method call that is an argument as the upper bound of its captured type
(JDK-6391995), against JLS §15.12.3: for those calls the upper bound of the type given by the solver
is compared.
