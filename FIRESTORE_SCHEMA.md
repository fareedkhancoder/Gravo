# Gravo - Cloud Firestore Database Schema

This document outlines the complete NoSQL database structure, collections, subcollections, documents, and fields used in the Gravo Firebase Firestore database.

---

## 1. `accountDeletionRequest` (Collection)
Tracks user account deletion requests and 7-day grace period status.
- **Document ID:** `uid` (Firebase Auth UID)
- **Fields:**
  - `status`: `String` ("pending" | "canceled" | "deleted")
  - `requestedAt`: `Timestamp`
  - `canceledAt`: `Timestamp` (optional)
  - `scheduledDeletionAt`: `Timestamp`

---

## 2. `users` (Collection)
Stores customer profile information and their private subcollections.
- **Document ID:** `uid` (Firebase Auth UID)
- **Fields:**
  - `uid`: `String`
  - `name` / `fullName`: `String`
  - `email`: `String` (optional)
  - `phone`: `String`
  - `avatarUrl` / `profileImage`: `String` (optional)
  - `defaultAddressId`: `String` (ID of the default selected address)
  - `profileCompleted`: `Boolean`
  - `profileSchemaVersion`: `Number`
  - `lifetimeStats`: `Map` (Stores user order statistics)
    - `lifetimeSpendingPaise`: `Number` (Total amount spent in paise)
    - `lifetimeOrderCount`: `Number` (Total number of orders placed)
  - `createdAt`: `Timestamp`
  - `updatedAt`: `Timestamp`

### Subcollections under `users/{uid}`:

#### a. `addresses` (Subcollection)
- **Document ID:** Auto-generated ID (`addressId`)
- **Fields:**
  - `addressId`: `String`
  - `fullName`: `String`
  - `phone`: `String`
  - `alternatePhone`: `String` (optional)
  - `houseNo`: `String`
  - `street`: `String`
  - `landmark`: `String` (optional)
  - `city`: `String`
  - `state`: `String`
  - `pincode`: `String` (6 digits)
  - `type`: `String` ("HOME" | `WORK`)
  - `default`: `Boolean` (true for default address)
  - `latitude`: `Number`
  - `longitude`: `Number`

#### b. `cart` (Subcollection)
- **Document ID:** `cart` (Single document representing active cart state)
- **Fields:**
  - `items`: `Map` or `Array` of cart items
  - `updatedAt`: `Timestamp`

#### c. `wishlist` (Subcollection)
- **Document ID:** `productId`
- **Fields:**
  - `productId`: `String`
  - `addedAt`: `Timestamp`

#### d. `feedback` (Subcollection)
- **Document ID:** `feedbackId`
- **Fields:**
  - `feedbackId`: `String`
  - `message`: `String`
  - `timestamp`: `Timestamp`

---

## 3. `products` (Collection)
Stores the master product catalog.
- **Document ID:** `productId`
- **Fields:**
  - `productId`: `String`
  - `name`: `String`
  - `description`: `String`
  - `price`: `Number`
  - `mrp`: `Number`
  - `categoryId`: `String`
  - `imageUrls`: `Array` of `String` (Original product image URLs for Detail Screen)
  - `tUrl`: `String` (Thumbnail image URL for Home Screen and small grids)
  - `sUrl`: `String` (Search result image URL for search listings)
  - `isActive`: `Boolean`
  - `clickCount`: `Number`
  - `tags_lowercase`: `Array` of `String`

---

## 4. `categories` (Collection)
Stores product categories.
- **Document ID:** `categoryId`
- **Fields:**
  - `categoryId`: `String`
  - `name`: `String`
  - `iconUrl`: `String`
  - `sortOrder`: `Number`

---

## 5. `banners` (Collection)
Stores promotional banners displayed on the Home screen.
- **Document ID:** `bannerId`
- **Fields:**
  - `bannerId`: `String`
  - `title`: `String`
  - `imageUrl`: `String`
  - `targetUrl`: `String` (optional)
  - `sortOrder`: `Number`

---

## 6. `analytics` (Collection)
Stores operational metadata such as pincode serviceability.
- **Document ID:** `pincode-{pincode}` (e.g., `pincode-243001`)
- **Fields:**
  - `isServiceable`: `Boolean`
  - `pincode`: `String`
  - `zone`: `String` (optional)

---

## 7. `orders` (Collection)
Stores customer orders and status updates.
- **Document ID:** `orderId`
- **Fields:**
  - `orderId`: `String`
  - `userId`: `String`
  - `items`: `Array` of order item objects
  - `totalAmount`: `Number`
  - `status`: `String` ("placed" | "confirmed" | "shipped" | "delivered" | "cancelled")
  - `address`: `Map` (Delivery address snapshot)
  - `paymentGatewayOrderId`: `String`
  - `createdAt`: `Timestamp`
