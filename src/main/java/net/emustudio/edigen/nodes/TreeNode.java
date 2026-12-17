/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.nodes;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

/**
 * A node of the specification tree. Children keep insertion order and are compared by identity.
 */
public abstract class TreeNode {
    private final List<TreeNode> children = new ArrayList<>();
    private TreeNode parent;
    private Integer line;

    public TreeNode getChild(int index) {
        return children.get(index);
    }

    /**
     * Returns a snapshot of the children, so the tree can be modified while iterating.
     *
     * @return the children in insertion order
     */
    public List<TreeNode> getChildren() {
        return new ArrayList<>(children);
    }

    /**
     * Returns a snapshot of the children of the given type.
     *
     * @param type the requested node type
     * @param <T>  the requested node type
     * @return the matching children in insertion order
     */
    public <T extends TreeNode> List<T> getChildren(Class<T> type) {
        List<T> result = new ArrayList<>();
        for (TreeNode child : children) {
            if (type.isInstance(child)) {
                result.add(type.cast(child));
            }
        }
        return result;
    }

    /**
     * Returns all descendants of the given type in pre-order.
     *
     * @param type the requested node type
     * @param <T>  the requested node type
     * @return the matching descendants
     */
    public <T extends TreeNode> List<T> getDescendants(Class<T> type) {
        List<T> result = new ArrayList<>();
        for (TreeNode child : children) {
            if (type.isInstance(child)) {
                result.add(type.cast(child));
            }
            result.addAll(child.getDescendants(type));
        }
        return result;
    }

    public int childCount() {
        return children.size();
    }

    /**
     * Appends the child, detaching it from its previous parent first.
     *
     * @param child the child node
     */
    public void addChild(TreeNode child) {
        if (child.parent != null) {
            child.remove();
        }
        child.parent = this;
        children.add(child);
    }

    /**
     * Detaches this node from its parent.
     */
    public void remove() {
        parent.children.removeIf(child -> child == this);
        parent = null;
    }

    /**
     * Returns the source line used in error messages.
     *
     * @return the line number, or null if the node was not parsed from the source
     */
    public Integer getLine() {
        return line;
    }

    public void setLine(Integer line) {
        this.line = line;
    }

    /**
     * Prints the subtree, one node per line, indented by depth.
     *
     * @param output the stream to write to
     */
    public void dump(PrintStream output) {
        print(output, 0);
        output.println("---------------");
    }

    private void print(PrintStream output, int indent) {
        output.println("  ".repeat(indent) + this);
        for (TreeNode child : children) {
            child.print(output, indent + 1);
        }
    }
}
