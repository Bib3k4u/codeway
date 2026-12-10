package com.codeway.interview;

import java.util.*;

/** The topics (patterns) an interview can be about. "mixed" draws from all of them. */
public enum Topic {
    ARRAYS_HASHING("arrays-hashing", "Arrays & Hashing", "frequency maps, sets, prefix sums, grouping, duplicates"),
    TWO_POINTERS("two-pointers", "Two pointers", "sorted arrays, pairs, partitioning, in-place compaction"),
    SLIDING_WINDOW("sliding-window", "Sliding window", "longest or shortest subarray / substring under a condition"),
    STACK("stack", "Stack", "matching, monotonic stack, expression evaluation, next greater element"),
    BINARY_SEARCH("binary-search", "Binary search", "sorted or rotated arrays, searching on the answer"),
    LINKED_LIST("linked-list", "Linked list", "reversal, cycles, merging, fast and slow pointers, node removal"),
    TREES("trees", "Trees", "binary tree traversals, depth, paths, BST properties, lowest common ancestor"),
    HEAP("heap", "Heap / priority queue", "top-k, merging sorted streams, scheduling, running median"),
    RECURSION_BACKTRACKING("recursion-backtracking", "Recursion & backtracking", "subsets, permutations, combinations, constraint search"),
    GRAPHS("graphs", "Graphs", "BFS, DFS, connected components, grids, topological order, shortest path"),
    DP("dynamic-programming", "Dynamic programming", "1-D and 2-D states, knapsack style, sequences, grids"),
    GREEDY("greedy", "Greedy", "local choices that stay optimal, scheduling, jump problems"),
    INTERVALS("intervals", "Intervals", "merging, inserting, overlapping, meeting-room style problems");

    public final String id, label, covers;

    Topic(String id, String label, String covers) { this.id = id; this.label = label; this.covers = covers; }

    public static Optional<Topic> find(String id) {
        return Arrays.stream(values()).filter(t -> t.id.equals(id)).findFirst();
    }

    /** What a topic's problem can use from the data-structure side, so a "Linked list" problem ships its node class. */
    public boolean needsStructure() { return this == LINKED_LIST || this == TREES; }
}
