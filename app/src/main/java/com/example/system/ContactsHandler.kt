package com.example.system

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.example.data.ConnectionLogRepository
import com.example.network.PhoneLinkClient
import com.example.protocol.ContactItem
import com.example.protocol.ContactsListPayload
import com.example.protocol.MessageTypes
import com.example.protocol.PermissionMissingPayload

class ContactsHandler(
    private val context: Context,
    private val client: PhoneLinkClient,
    private val logRepository: ConnectionLogRepository
) {
    fun handleContactsRequest(offset: Int, limit: Int) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            logRepository.warn("CONTACTS", "Missing READ_CONTACTS permission; sending permission_missing")
            client.send(
                MessageTypes.PERMISSION_MISSING,
                PermissionMissingPayload(
                    requestType = MessageTypes.CONTACTS_REQUEST,
                    permission = Manifest.permission.READ_CONTACTS,
                    message = "Contacts permission is not granted on the phone."
                )
            )
            return
        }

        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, 200)
        val contactsMap = LinkedHashMap<Long, Pair<String, MutableList<String>>>()

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )

        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} ASC"
            )?.use { cursor ->
                val idxId = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val idxName = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                val idxNum = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)

                while (cursor.moveToNext()) {
                    val contactId = if (idxId >= 0) cursor.getLong(idxId) else continue
                    val name = if (idxName >= 0) cursor.getString(idxName).orEmpty() else ""
                    val number = if (idxNum >= 0) cursor.getString(idxNum).orEmpty().trim() else ""
                    if (number.isBlank()) continue

                    val entry = contactsMap.getOrPut(contactId) { name to mutableListOf() }
                    if (number !in entry.second) {
                        entry.second.add(number)
                    }
                }
            }
        }

        val allContacts = contactsMap.entries.map { (id, pair) ->
            ContactItem(id = id, name = pair.first, numbers = pair.second)
        }
        val total = allContacts.size
        val fromIndex = safeOffset.coerceAtMost(total)
        val toIndex = (fromIndex + safeLimit).coerceAtMost(total)
        val page = allContacts.subList(fromIndex, toIndex)

        client.send(
            MessageTypes.CONTACTS_LIST,
            ContactsListPayload(
                contacts = page,
                offset = safeOffset,
                limit = safeLimit,
                total = total,
                hasMore = toIndex < total
            )
        )
    }
}
