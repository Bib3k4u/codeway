package com.codeway.interview;

import java.util.*;

/**
 * The different KINDS of problem inside one topic. Left alone, the model writes the easiest shape every time (an int[] and a HashMap), so
 * a learner who practises "Arrays & Hashing" for days sees the same problem again and again. Each new problem is given one angle to be
 * built around, chosen to be the one the bank (and this learner) has seen least, plus a random setting for the story.
 */
final class ProblemAngles {
    private ProblemAngles() {}

    record Angle(String key, String brief) {}

    private static Angle a(String key, String brief) { return new Angle(key, brief); }

    private static final Map<Topic, List<Angle>> ANGLES = new EnumMap<>(Topic.class);
    static {
        ANGLES.put(Topic.ARRAYS_HASHING, List.of(
                a("strings-letters", "Strings and letter counts: grouping, comparing or rearranging words by the letters they use (anagram-like, isomorphic or ransom-note-like tasks). Input is a String, a String[] or a List<String>, not an int[]."),
                a("prefix-sums", "Prefix sums or running totals over a numeric array: count or find ranges with a property (sum divisible by k, equal numbers of two values, many range queries answered fast). Input is an int[] (plus a queries int[][] if it fits)."),
                a("grid-matrix", "A 2-D grid: derived or in-place transformations, row/column/diagonal bookkeeping, validity checks, spiral or diagonal order, zeroing rows and columns. Input is an int[][] or char[][]."),
                a("event-logs", "Event logs or records given as Strings or parallel arrays (user, time, action): aggregate per key, top entries by count, first or last occurrence, grouping into sessions. Input is a String[] or String[][] or several arrays."),
                a("stateful-class", "A small stateful class: the Solution has two or three methods that are called in a sequence (for example record(...) then query(...)); the tests call them in order on one instance. Backed by maps or arrays."),
                a("pairs-relations", "Pairs or triples related through a map, but NOT the classic two-sum: count pairs whose difference, product or xor meets a rule, pairs across two different arrays, complementary durations."),
                a("duplicates-sets", "Duplicates and sets: duplicates within a distance k, the first unique element, missing and extra numbers in a range, the longest run of consecutive values, what two lists have in common."),
                a("custom-ordering", "Sorting with a custom rule or counting: arrange by frequency then value, merge records by a key, build the largest number from pieces, relative order defined by another array. Input is an int[] or String[]."),
                a("frequency-rules", "Frequency questions: majority and near-majority elements, the k most common items with a tie-break rule, values that occur exactly k times, the most common word that is not banned."),
                a("in-place-arrays", "In-place or O(1)-extra-space array work: rotate, move or remove values, product of everything except self, running max or min, reverse segments, rearrange by a rule."),
                a("parse-encode", "Parsing and encoding strings: run-length encode or decode, expand a compact format, split a command line or CSV-like line, validate a small format, normalise a path."),
                a("two-collections", "Combining two collections: intersection with counts, difference of two inventories, merge by key, longest common prefix of many strings, rank one list by another."),
                a("points-coordinates", "Points and coordinates kept in a hash of pairs: visited cells on a path, points on one line, rectangles or boomerangs counted from points. Input is an int[][] of points or a String of moves."),
                a("bit-tricks", "Counting with bits or xor: the value that appears an odd number of times, pairs with a given xor, grouping by a bit pattern, subsets by a bit property."),
                a("range-updates", "Many range updates applied to an array (a difference array or a sweep over events), then the final array or a question about overlaps, such as the busiest moment or booking conflicts."),
                a("last-seen-index", "A map of last-seen positions: longest stretch without a repeat, closest equal values, the smallest distance between matching items, distinct counts in stretches."),
                a("group-by-key", "Grouping by a computed key: words by a shifted letter pattern, points by slope, items by a canonical form; the groups are returned in a deterministic order."),
                a("single-pass-state", "One pass with a tiny state: majority vote, first non-repeating character of a stream so far, running maximum frequency, the best result after each element."),
                a("bookkeeping", "Resource bookkeeping with maps: orders against an inventory, seat reservations that may conflict, timestamp-based rate limits, a leaderboard where ties are broken by a rule."),
                a("map-of-lists", "A map of lists built from pairs (friends, dependencies, aliases) and a question answered without a full graph search: mutual friends, who has no connections, a chain of aliases resolved to its end.")));

        ANGLES.put(Topic.TWO_POINTERS, List.of(
                a("sorted-pair-variants", "Pairs or triples in a sorted array under a rule that is NOT the classic target sum (closest to a target, differences, counting pairs under a limit)."),
                a("partition-in-place", "Partition or compact an array in place by a predicate while keeping a stated order, with the count of kept items returned."),
                a("string-subsequence", "Two strings walked together: subsequence checks, merging, comparing with backspaces or wildcards. Input is Strings."),
                a("palindrome-variants", "Palindromes with a twist: allow one deletion, ignore some characters, longest palindrome around centres. Input is a String."),
                a("area-and-container", "Maximising an area or a score between two ends that move inwards, with a rule about which end to move."),
                a("dedupe-allow-k", "Remove duplicates in place but allow each value up to k times, or keep runs of a limited length."),
                a("three-way-sort", "Sort or group values into three categories in one pass (like the Dutch flag) with an unusual rule for the categories."),
                a("fast-slow-array", "Fast and slow pointers on an array treated as a sequence of jumps: find a cycle or a duplicate without extra memory.")));
        ANGLES.put(Topic.SLIDING_WINDOW, List.of(
                a("distinct-limit", "Longest stretch with at most k distinct items (characters, fruit types, colours). Input is a String or an int[]."),
                a("cover-requirements", "Shortest stretch that covers a set of requirements (letters with counts, required tags). Input is Strings or lists."),
                a("fixed-window-stats", "A fixed-size window and a statistic per window: maximum, number of distinct values, average above a threshold. Input is an int[]."),
                a("count-subarrays-bound", "Count subarrays whose sum or product stays under a bound, for positive numbers. Input is an int[]."),
                a("flip-budget", "Longest stretch after repairing at most k items (flipping bits, replacing letters). Input is a String or int[]."),
                a("anagram-windows", "Find every window of a string that is a rearrangement of a pattern. Input is two Strings."),
                a("timestamp-window", "Events with timestamps and a time window: the busiest window, the first moment a limit is exceeded. Input is an int[] of times."),
                a("monotone-window-max", "The maximum or minimum of every window, using a deque or similar. Input is an int[].")));
        ANGLES.put(Topic.STACK, List.of(
                a("brackets-wildcards", "Bracket matching with several kinds of brackets or a wildcard character. Input is a String."),
                a("next-greater", "Monotonic stack: next greater or smaller element, waiting days, how far each value sees. Input is an int[]."),
                a("expression-eval", "Evaluate or simplify an expression: reverse Polish notation, a calculator with + - * / and parentheses. Input is a String or String[]."),
                a("remove-adjacent", "Repeatedly remove adjacent duplicates or groups of k equal letters. Input is a String."),
                a("path-simplify", "Simplify a file path or a command history with undo steps. Input is a String or String[]."),
                a("histogram-areas", "Largest rectangle or the water trapped between bars. Input is an int[]."),
                a("nested-decode", "Decode a nested encoded string such as 3[ab2[c]]. Input is a String."),
                a("collisions", "Simulate collisions or cancelling moves where items meet in a line. Input is an int[]."),
                a("span-counting", "How many consecutive previous items are not greater than each item (a span). Input is an int[].")));
        ANGLES.put(Topic.BINARY_SEARCH, List.of(
                a("bounds-duplicates", "First or last position, or how many times, a value appears in a sorted array with duplicates."),
                a("rotated-array", "A rotated sorted array: find the minimum, a target, or the rotation count."),
                a("search-on-answer", "Search on the answer: the smallest capacity, speed or time that makes something possible, checked by a simple feasibility function."),
                a("sorted-matrix", "A matrix whose rows or columns are sorted: find a value or the k-th smallest. Input is an int[][]."),
                a("peak-finding", "Find a peak or a valley in a sequence that rises and falls."),
                a("integer-math", "Integer arithmetic by searching: integer square root, power, the smallest number whose square or product passes a limit."),
                a("count-in-range", "Count items in a value range in a sorted array, or the closest value to a target, using lower and upper bounds."),
                a("two-sorted-arrays", "Combine two sorted arrays without merging them fully (the k-th element or the median).")));
        ANGLES.put(Topic.LINKED_LIST, List.of(
                a("reverse-parts", "Reverse a part of a list or reverse in groups of k."),
                a("cycle-entry", "Detect a cycle and find where it starts."),
                a("merge-lists", "Merge sorted lists, two or k of them."),
                a("remove-nth", "Remove a node counted from the end, or remove nodes by a rule, in one pass."),
                a("reorder-palindrome", "Reorder a list (first, last, second, second-to-last) or check whether it reads the same both ways."),
                a("partition-list", "Partition a list around a value or into odd and even positions keeping the order."),
                a("add-numbers", "Add two numbers stored as lists of digits, in either digit order."),
                a("intersection-nodes", "Find where two lists join, or the middle of a list, without extra memory.")));
        ANGLES.put(Topic.TREES, List.of(
                a("depth-balance", "Depth, diameter or height balance of a binary tree."),
                a("path-sums", "Path sums: root-to-leaf, or any downward path, counted or maximised."),
                a("bst-properties", "Binary search tree: validate it, find the k-th smallest, sum a value range."),
                a("ancestors", "Lowest common ancestor or the distance between two nodes."),
                a("level-views", "Level order variants: zigzag, the right-side view, the average of each level."),
                a("build-from-orders", "Build a tree from two traversals, or from a sorted array."),
                a("symmetry-compare", "Compare trees: same shape, mirror image, one is a subtree of the other."),
                a("good-nodes", "Count or collect nodes that satisfy a rule relative to the path from the root.")));
        ANGLES.put(Topic.HEAP, List.of(
                a("top-k", "Top k by frequency, distance or score with a tie-break rule."),
                a("merge-sorted", "Merge several sorted arrays or find the smallest range covering all of them."),
                a("task-cooldown", "Schedule tasks with a cooldown and compute the total time or the order."),
                a("running-median", "A running median or a running k-th largest as values arrive (the input is the whole array, the answer is per step)."),
                a("rearrange-no-adjacent", "Rearrange letters or items so equal ones are never adjacent."),
                a("meeting-rooms", "How many rooms or workers are needed for overlapping jobs."),
                a("min-cost-combining", "Repeatedly combine the two smallest items at a cost and find the total (ropes, files, sticks)."),
                a("k-closest", "The k closest points or numbers to a target.")));
        ANGLES.put(Topic.RECURSION_BACKTRACKING, List.of(
                a("subsets-duplicates", "Subsets or combinations of a list that may contain duplicates, without repeated answers."),
                a("permutations-rule", "Permutations under a rule (no equal neighbours, fixed positions, a forbidden pattern)."),
                a("combination-sum", "Combinations that add up to a target, with reuse rules."),
                a("n-queens-style", "Place items on a board so none attack or conflict, and count or list the ways."),
                a("word-search", "Find a word as a path in a letter grid. Input is a char[][] and a String."),
                a("generate-valid", "Generate all valid strings of some kind (parentheses, binary strings without a pattern)."),
                a("partition-strings", "Split a string into pieces that each satisfy a rule (palindromes, dictionary words) and list or count the splits."),
                a("digits-to-letters", "Map digits or codes to letters and produce every possible text.")));
        ANGLES.put(Topic.GRAPHS, List.of(
                a("grid-regions", "Count or measure regions in a grid (islands, enclosed areas). Input is a char[][] or int[][]."),
                a("shortest-grid", "Shortest path in a grid with obstacles or keys, using BFS."),
                a("course-order", "Order tasks with prerequisites, or detect that it is impossible (topological order)."),
                a("components-union", "Connected components or groups from pairs (accounts, friends, similar strings), union-find friendly."),
                a("bipartite-colour", "Can the nodes be split into two groups with no conflict inside a group."),
                a("weighted-paths", "Cheapest path or time for a signal to reach everyone, with weights."),
                a("multi-source-spread", "Spreading from several starting points at once (rotting, flooding, fire) and the time until it ends."),
                a("word-transform", "Shortest chain of single-letter changes between two words through a word list."),
                a("redundant-edge", "Find the edge that makes a tree into a cycle, or check that a graph is a tree.")));
        ANGLES.put(Topic.DP, List.of(
                a("one-d-choices", "A one-dimensional choice per step (climbing, robbing, painting) with a twist rule."),
                a("coin-knapsack", "Coin change or knapsack: the fewest items, the number of ways, or whether a total is reachable."),
                a("sequence-dp", "Longest increasing or common subsequence, or the edit distance between two strings."),
                a("grid-paths", "Paths or costs in a grid with obstacles or special cells. Input is an int[][]."),
                a("subset-partition", "Split numbers into groups with equal sums or a smallest difference."),
                a("string-decoding", "Count the ways to decode, split or build a string, or find palindromic parts."),
                a("stock-states", "Buy and sell with a cooldown, fees or a limit on transactions (state machine)."),
                a("interval-dp", "A best result over ranges of an array that depends on splitting the range (burst balloons style).")));
        ANGLES.put(Topic.GREEDY, List.of(
                a("interval-selection", "Choose the most non-overlapping intervals, or remove the fewest to make them disjoint."),
                a("jump-reach", "Jump games: can you reach the end, the fewest jumps, with a rule for the jump length."),
                a("circular-route", "A circular route with gains and costs: where to start so it can be completed (gas station style)."),
                a("pairing-assign", "Assign items to the best partner (cookies to children, tasks to workers) with sorting."),
                a("partition-labels", "Cut a string into as many parts as possible under a rule about repeated letters."),
                a("candy-ratings", "Distribute the minimum so that each item meets a rule relative to its neighbours."),
                a("buy-sell-greedy", "Maximise profit with unlimited trades, or with a fee, using local decisions."),
                a("arrows-platforms", "The fewest arrows, platforms or stops to cover or serve every interval.")));
        ANGLES.put(Topic.INTERVALS, List.of(
                a("merge-all", "Merge overlapping intervals into the smallest set."),
                a("insert-one", "Insert a new interval into a sorted, disjoint list and merge as needed."),
                a("min-rooms", "The least number of rooms or machines for a set of meetings."),
                a("intersections", "The overlap between two lists of sorted intervals."),
                a("free-time", "The free gaps common to several people's schedules."),
                a("remove-covered", "Count or remove intervals fully covered by another."),
                a("booking-conflicts", "Booking requests in order: accept a request only if it conflicts with none accepted so far, and report the outcome."),
                a("burst-points", "The fewest points that touch every interval.")));
    }

    static final List<String> SETTINGS = List.of(
            "a public library", "an airport", "a music streaming app", "a warehouse", "a hospital ward schedule", "a chess club",
            "a farm co-operative", "a ride-sharing app", "a bakery", "a space mission control room", "a school timetable", "a weather station",
            "an online marketplace", "a film festival", "a hiking trail network", "a recycling plant", "a bank's fraud team",
            "a multiplayer game server", "a coffee roastery", "a newsroom", "a museum", "a train timetable", "a sports league", "a smart-home hub");

    static List<Angle> of(Topic topic) { return ANGLES.getOrDefault(topic, List.of()); }

    static Optional<Angle> find(Topic topic, String key) { return of(topic).stream().filter(x -> x.key.equals(key)).findFirst(); }

    /**
     * The angle to build the next problem around: the one used least so far in this topic, with anything the learner has already
     * met counting heavily against it. Ties are broken at random, so two learners (or two runs) do not always get the same one.
     *
     * @param used how many stored problems use each angle key
     * @param met  angle keys the learner has already been asked
     */
    static Angle choose(Topic topic, Map<String, Integer> used, Collection<String> met, Random random) {
        List<Angle> all = of(topic);
        if (all.isEmpty()) return null;
        Map<Angle, Integer> score = new HashMap<>();
        for (Angle x : all) score.put(x, used.getOrDefault(x.key, 0) + (Collections.frequency(met, x.key) > 0 ? 100 : 0));
        int best = Collections.min(score.values());
        List<Angle> ties = all.stream().filter(x -> score.get(x) == best).toList();
        return ties.get(random.nextInt(ties.size()));
    }
}
