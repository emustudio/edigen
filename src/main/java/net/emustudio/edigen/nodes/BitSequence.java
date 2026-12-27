/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.nodes;

import java.math.BigInteger;
import java.util.BitSet;
import java.util.Objects;

/**
 * A growable sequence of bits. Unlike {@link BitSet}, it has an explicit length, so trailing zeroes are significant.
 */
public class BitSequence {
    private static final int BITS_PER_HEX_DIGIT = 4;

    private final BitSet bitSet;
    private int length;

    /**
     * Creates an empty sequence.
     */
    public BitSequence() {
        this(0);
    }

    /**
     * Creates a sequence of zeroes.
     *
     * @param length the sequence length, in bits
     */
    public BitSequence(int length) {
        this(new BitSet(length), length);
    }

    /**
     * Creates a sequence filled with one value.
     *
     * @param length the sequence length, in bits
     * @param value  the value of every bit
     */
    public BitSequence(int length, boolean value) {
        this(length);
        bitSet.set(0, length, value);
    }

    private BitSequence(BitSet bitSet, int length) {
        this.bitSet = bitSet;
        this.length = length;
    }

    /**
     * Parses a binary number; leading zeroes are kept.
     *
     * @param number the binary digits, without a prefix
     * @return the bit sequence
     * @throws NumberFormatException if the input contains invalid characters
     */
    public static BitSequence fromBinary(String number) {
        return parse(number, 1);
    }

    /**
     * Parses a hexadecimal number; leading zeroes are kept.
     *
     * @param number the hexadecimal digits, without a prefix
     * @return the bit sequence, with 4 bits per digit
     * @throws NumberFormatException if the input contains invalid characters
     */
    public static BitSequence fromHexadecimal(String number) {
        return parse(number, BITS_PER_HEX_DIGIT);
    }

    private static BitSequence parse(String number, int bitsPerDigit) {
        BitSequence bits = new BitSequence(number.length() * bitsPerDigit);
        for (int i = 0; i < number.length(); i++) {
            int digit = Character.digit(number.charAt(i), 1 << bitsPerDigit);
            if (digit == -1) {
                throw new NumberFormatException("Invalid digit in number: " + number);
            }
            for (int bit = 0; bit < bitsPerDigit; bit++) {
                int weight = 1 << (bitsPerDigit - 1 - bit);
                bits.set(i * bitsPerDigit + bit, (digit & weight) != 0);
            }
        }
        return bits;
    }

    /**
     * Returns the bit at the given index.
     *
     * @param index the bit index, starting at zero
     * @return the bit value
     * @throws IndexOutOfBoundsException if the index is outside the sequence
     */
    public boolean get(int index) {
        return bitSet.get(Objects.checkIndex(index, length));
    }

    /**
     * Sets the bit at the given index. The sequence grows if it is shorter.
     *
     * @param index the bit index, starting at zero
     * @param value the bit value
     */
    public void set(int index, boolean value) {
        bitSet.set(index, value);
        length = Math.max(length, index + 1);
    }

    public int getLength() {
        return length;
    }

    /**
     * Checks that every bit has the given value; an empty sequence always passes.
     *
     * @param value the expected bit value
     * @return true if no bit differs from the value
     */
    public boolean containsOnly(boolean value) {
        return bitSet.cardinality() == (value ? length : 0);
    }

    /**
     * Checks whether this sequence begins with another one.
     *
     * @param prefix the expected leading bits
     * @return true if the leading bits are equal to the prefix
     */
    public boolean startsWith(BitSequence prefix) {
        return prefix.length <= length && subSequence(0, prefix.length).equals(prefix);
    }

    /**
     * Appends another sequence to the end of this one.
     *
     * @param bits the sequence to append
     */
    public void append(BitSequence bits) {
        bits.bitSet.stream().forEach(index -> bitSet.set(length + index));
        length += bits.length;
    }

    /**
     * Splits the sequence into pieces of equal length; the last one may be shorter.
     *
     * @param bitsPerPiece the number of bits in each piece
     * @return the pieces; one empty piece if this sequence is empty
     */
    public BitSequence[] split(int bitsPerPiece) {
        int count = Math.max(1, (length + bitsPerPiece - 1) / bitsPerPiece);
        BitSequence[] pieces = new BitSequence[count];
        for (int i = 0; i < count; i++) {
            int start = i * bitsPerPiece;
            pieces[i] = subSequence(start, Math.min(bitsPerPiece, length - start));
        }
        return pieces;
    }

    /**
     * Returns a copy of a part of this sequence.
     *
     * @param start  the index of the first bit
     * @param length the length of the part, in bits
     * @return the new sequence
     * @throws IndexOutOfBoundsException if the part exceeds this sequence
     */
    public BitSequence subSequence(int start, int length) {
        Objects.checkFromIndexSize(start, length, this.length);
        return new BitSequence(bitSet.get(start, start + length), length);
    }

    /**
     * Returns the bitwise AND of two sequences.
     *
     * @param other the second sequence
     * @return the new sequence, as long as the shorter of the two
     */
    public BitSequence and(BitSequence other) {
        BitSequence result = subSequence(0, Math.min(length, other.length));
        result.bitSet.and(other.bitSet);
        return result;
    }

    @Override
    public boolean equals(Object object) {
        if (!(object instanceof BitSequence)) {
            return false;
        }
        BitSequence other = (BitSequence) object;
        return length == other.length && bitSet.equals(other.bitSet);
    }

    @Override
    public int hashCode() {
        return Objects.hash(length, bitSet);
    }

    /**
     * Returns the bits as a binary number, including leading zeroes.
     *
     * @return the binary digits
     */
    @Override
    public String toString() {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < length; i++) {
            result.append(bitSet.get(i) ? '1' : '0');
        }
        return result.toString();
    }

    /**
     * Returns the bits as a hexadecimal number, zero-padded from the left to whole digits.
     *
     * @return the lowercase hexadecimal digits; empty if this sequence is empty
     */
    public String toHexadecimal() {
        if (length == 0) {
            return "";
        }
        String number = new BigInteger(toString(), 2).toString(16);
        int digits = (length + BITS_PER_HEX_DIGIT - 1) / BITS_PER_HEX_DIGIT;
        return "0".repeat(digits - number.length()) + number;
    }
}
