/**
 * @file CreditCardDao.kt
 * @brief Room DAO for stored payment card records.
 *
 * Defines all database queries and mutations used to list, insert, update,
 * delete, rename, and pin saved card records.
 */
package com.masterrebatebank.wallet.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/**
 * @brief Data access object for the credit_cards table.
 */
@Dao
interface CreditCardDao {
    /**
     * @brief Observe all saved cards ordered by pinned state and recency.
     * @return Flow emitting the current saved card list.
     */
    @Query("SELECT * FROM credit_cards ORDER BY pinned DESC, timestamp DESC")
    fun getAllCards(): Flow<List<CreditCard>>

    /**
     * @brief Load all saved cards once.
     * @return Current saved card list.
     */
    @Query("SELECT * FROM credit_cards ORDER BY pinned DESC, timestamp DESC")
    suspend fun getAllCardsSnapshot(): List<CreditCard>

    /**
     * @brief Load a single card by database id.
     * @param cardId Database id of the card.
     * @return Matching card, or null when not found.
     */
    @Query("SELECT * FROM credit_cards WHERE id = :cardId")
    suspend fun getCardById(cardId: Long): CreditCard?

    /**
     * @brief Insert or replace a card row.
     * @param card Card entity to save.
     * @return Row id assigned by Room.
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCard(card: CreditCard): Long

    /**
     * @brief Load a card by primary account number.
     * @param cardNumber Primary card number.
     * @return Matching card, or null when not found.
     */
    @Query("SELECT * FROM credit_cards WHERE cardNumber = :cardNumber LIMIT 1")
    suspend fun getCardByNumber(cardNumber: String): CreditCard?

    /**
     * @brief Update a complete card entity.
     * @param card Card entity with updated fields.
     */
    @Update
    suspend fun updateCard(card: CreditCard)

    /**
     * @brief Delete a card entity.
     * @param card Card entity to remove.
     */
    @Delete
    suspend fun deleteCard(card: CreditCard)

    /**
     * @brief Delete a card by database id.
     * @param cardId Database id of the card.
     */
    @Query("DELETE FROM credit_cards WHERE id = :cardId")
    suspend fun deleteCardById(cardId: Long)

    /**
     * @brief Update the user-visible name for a card.
     * @param cardId Database id of the card.
     * @param name New card name.
     */
    @Query("UPDATE credit_cards SET cardName = :name, isCustomName = 1 WHERE id = :cardId")
    suspend fun updateCardName(cardId: Long, name: String)

    /**
     * @brief Toggle whether a card is pinned.
     * @param cardId Database id of the card.
     */
    @Query("UPDATE credit_cards SET pinned = NOT pinned WHERE id = :cardId")
    suspend fun togglePinned(cardId: Long)

    /**
     * @brief Count saved cards.
     * @return Number of rows in the credit_cards table.
     */
    @Query("SELECT COUNT(*) FROM credit_cards")
    suspend fun getCardCount(): Int

    /**
     * @brief Delete every saved card.
     */
    @Query("DELETE FROM credit_cards")
    suspend fun deleteAllCards()
}
