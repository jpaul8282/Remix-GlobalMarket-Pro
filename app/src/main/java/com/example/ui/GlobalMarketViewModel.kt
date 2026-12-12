package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.*
import com.example.util.PayoutExportFormat
import com.example.util.PayoutExportScope
import com.example.util.PayoutHistoryExporter
import com.google.firebase.firestore.FirebaseFirestoreException
import com.stripe.android.paymentsheet.PaymentSheet
import com.stripe.android.paymentsheet.PaymentSheetResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.UUID

enum class AppLanguage(val displayName: String, val flagUrl: String) {
    ENGLISH("English", "https://flagcdn.com/w20/us.png"),
    ESPANOL("Español", "https://flagcdn.com/w20/es.png"),
    FRANCAIS("Français", "https://flagcdn.com/w20/fr.png"),
    DEUTSCH("Deutsch", "https://flagcdn.com/w20/de.png"),
    CHINESE("中文", "https://flagcdn.com/w20/cn.png")
}

enum class TransactionSortOrder {
    NEWEST,
    OLDEST,
    HIGHEST_AMOUNT,
    LOWEST_AMOUNT
}

enum class LogTypeFilter {
    ALL,
    SCANNED_ITEMS,
    PAYMENTS,
    PAYOUTS
}

data class LocalPaymentRail(
    val id: String,
    val name: String,
    val feeText: String,
    val settlementTime: String,
    val description: String,
    val isInstant: Boolean = true
)

data class CurrencyInfo(
    val code: String,
    val symbol: String,
    val exchangeRate: Double,
    val flagUrl: String,
    val defaultCountry: String,
    val flagEmoji: String = "🌐",
    val region: String = "Global",
    val liveChangePercent: Double = 0.0
)

data class UserProfile(
    val name: String = "Jurgen-Paul Westerveld",
    val email: String = "westerveldjp@gmail.com",
    val initials: String = "JP",
    val role: String = "Admin / Global Merchant",
    val organization: String = "GLABA Marketing Pro Corp",
    val orgId: String = "org_6RsNhnGbSQ3s7rFPAoYfQjA",
    val isTwoFactorEnabled: Boolean = true,
    val autoConvertPayouts: Boolean = true,
    val emailNotifications: Boolean = true,
    val country: String = "Netherlands",
    val currency: String = "EUR",
    val phone: String = "+31 20 794 0820",
    val stripeSandbox: String = "fittrack",
    val stripeCustomerId: String? = null,
    val activeSubscriptionPlan: String = "Free / Developer Tier",
    val stripeSubscriptionId: String? = null
)

data class MarketingCampaign(
    val id: String,
    val title: String,
    val tag: String,
    val promoCode: String,
    val discountPercent: Int,
    val shortUrl: String,
    val shareMessage: String
)

enum class PayoutMethodType(val id: String, val displayName: String, val subtitle: String) {
    BANK_WIRE("bank_wire", "Bank Wire Transfer", "SWIFT / IBAN / Direct Interbank Wire"),
    PAYPAL("paypal", "PayPal", "Instant digital wallet payout"),
    STRIPE_PAYOUT("stripe_payout", "Stripe Live Payout", "Stripe API v1/payouts (Standard / Instant)")
}

data class StripePayoutUiState(
    val isKeyConfigured: Boolean = false,
    val isPublishableKeyConfigured: Boolean = false,
    val isPublishableKeyMistakenForSecret: Boolean = false,
    val isLiveMode: Boolean = false,
    val environmentLabel: String = "API KEY REQUIRED",
    val connectionHealth: StripeConnectionHealth = StripeConnectionHealth.KEY_REQUIRED,
    val maskedKeyPreview: String = "Not configured in Secrets",
    val maskedPublishableKeyPreview: String = "Not configured in Secrets",
    val connectedAccountId: String? = null,
    val accountId: String? = null,
    val accountBusinessName: String? = null,
    val accountCountry: String? = null,
    val accountDefaultCurrency: String? = null,
    val payoutsEnabled: Boolean = false,
    val chargesEnabled: Boolean = false,
    val isRestrictedKey: Boolean = false,
    val externalAccounts: List<StripeExternalAccount> = emptyList(),
    val selectedDestinationId: String? = null,
    val selectedExternalAccountCurrencyCode: String = "EUR",
    val selectedSpeedMethod: String = "standard", // "standard" or "instant"
    val isLoadingBalance: Boolean = false,
    val isCheckingConnection: Boolean = false,
    val isSubmittingPayout: Boolean = false,
    val isCancelingPayoutId: String? = null,
    val availableBalances: List<StripeCurrencyBalance> = emptyList(),
    val pendingBalances: List<StripeCurrencyBalance> = emptyList(),
    val remotePayouts: List<StripePayoutItem> = emptyList(),
    val lastStripePayout: StripePayoutItem? = null,
    val lastLatencyMs: Long? = null,
    val lastRequestId: String? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val lastSyncedEpochMs: Long? = null,
    val legacyManusDisconnected: Boolean = true,
    val fitTrackModus: StripeFitTrackModus = StripeFitTrackModus.SANDBOX,
    val hasLiveKeyParity: Boolean = false,
    val hasVerifiedRemoteEurAccount: Boolean? = null
)

data class BankWireDetails(
    val bankName: String = "ING Bank N.V.",
    val accountHolderName: String = "J.P. Westerveld",
    val accountNumberOrIban: String = "NL43INGB0006372146",
    val swiftBic: String = "INGBL2A",
    val routingNumber: String = "INGBL2A",
    val country: String = "Netherlands",
    val intermediaryBank: String = "ING Bank Amsterdam (SEPA)"
)

data class PayPalDetails(
    val paypalEmailOrId: String = "westerveldjp@gmail.com",
    val recipientName: String = "Jurgen-Paul Westerveld",
    val phoneOrPaypalMe: String = "paypal.me/jpwesterveld",
    val accountType: String = "Business Premier"
)

data class PartnerRegistrationEntity(
    val id: String,
    val businessName: String,
    val contactName: String,
    val email: String,
    val country: String,
    val iban: String,
    val bic: String,
    val dealCode: String,
    val discountPercent: Int = 25,
    val merchantId: String,
    val apiKey: String,
    val timestamp: Long = System.currentTimeMillis()
)

data class MerchantPayoutConfig(
    val selectedMethod: PayoutMethodType = PayoutMethodType.BANK_WIRE,
    val bankWire: BankWireDetails = BankWireDetails(),
    val payPal: PayPalDetails = PayPalDetails(),
    val autoDisburse: Boolean = true,
    val minimumPayoutThresholdUsd: Double = 50.0,
    val preferredCurrency: String = "USD"
)

sealed interface FirestorePayoutStreamState {
    data object Unavailable : FirestorePayoutStreamState
    data object Connecting : FirestorePayoutStreamState
    data class Live(
        val payouts: List<FirestoreOwnerPayoutRecord>,
        val lastEventEpochMs: Long,
        val latestStatusChange: String? = null
    ) : FirestorePayoutStreamState
    data class Error(val message: String) : FirestorePayoutStreamState
}

sealed interface StripeTerminalCheckoutState {
    data object Idle : StripeTerminalCheckoutState
    data object ValidatingInput : StripeTerminalCheckoutState
    data class TokenizingWithStripeSdk(
        val railLabel: String,
        val currencyCode: String
    ) : StripeTerminalCheckoutState
    data class Requires3dsAction(
        val challenge: Stripe3dsChallenge
    ) : StripeTerminalCheckoutState
    data class ConfirmingPaymentIntent(
        val paymentIntentId: String
    ) : StripeTerminalCheckoutState
    data class Succeeded(
        val receipt: StripeTerminalReceipt
    ) : StripeTerminalCheckoutState
    data class Failed(
        val errorCode: String,
        val message: String,
        val isRetryable: Boolean = true
    ) : StripeTerminalCheckoutState
}

class GlobalMarketViewModel(
    private val repository: TransactionRepository,
    private val firestoreRepository: com.example.data.FirestoreRepository? = null,
    private val stripePayoutGateway: StripePayoutGateway = StripePayoutGateway(),
    private val stripeTerminalProcessor: StripeTerminalPaymentProcessor = StripeTerminalPaymentProcessor(),
    private val currencyRepository: CurrencyRepository = StripeCurrencyRepository(),
    private val analyticsLogger: SalesTerminalAnalyticsLogger = SalesTerminalAnalytics.default,
    private val enterpriseAiRepository: EnterpriseAiRepository = FirebaseEnterpriseAiRepository(),
    private val customerPortalService: StripeCustomerPortalService = StripeCustomerPortalService(payoutGateway = stripePayoutGateway),
    private val simulatorSecurityGateway: SimulatorSecurityGateway = AndroidSimulatorSecurityGateway(),
    private val exchangeRateFetcher: suspend (String) -> Pair<Map<String, Double>, Boolean> = { base ->
        com.example.data.ExchangeRateClient.fetchRates(base)
    },
    private val departmentAiAnalyzer: DepartmentAiAnalyzer = FirebaseDepartmentAiAnalyzer()
) : ViewModel() {

    // Localization Translations
    private val translations = mapOf(
        AppLanguage.ENGLISH to mapOf(
            "app_title" to "GlobalMarket Pro",
            "hero_title" to "Sell Globally, Accept Payments Locally",
            "hero_desc" to "Reach customers worldwide with localized payment options and marketing automation.",
            "terminal_title" to "Global Payment Terminal",
            "amount" to "Amount (USD)",
            "currency" to "Target Currency",
            "pay_now" to "Pay Now",
            "checkout_title" to "Complete Payment",
            "card_number" to "Card Number",
            "expiry" to "Expiry Date",
            "cvv" to "CVV",
            "card_holder" to "Name on Card",
            "country" to "Country",
            "pay_button" to "Pay",
            "secure_payment" to "Secure payment encrypted",
            "active_sub" to "Active Subscription",
            "renew_date" to "Next Renewal",
            "org_id" to "Organization ID",
            "analytics_title" to "Global Sales Distribution",
            "sub_success" to "Payment Successful!",
            "sub_created" to "Subscription created successfully.",
            "history_title" to "Transaction History",
            "no_transactions" to "No transactions found yet.",
            "start_trial" to "Start Free Trial",
            "watch_demo" to "Watch Demo",
            "processing" to "Processing secure transaction...",
            "share_marketing" to "Share Marketing Campaign",
            "share_hub_title" to "Marketing & Growth Share Hub",
            "share_hub_subtitle" to "Distribute checkout links, promo campaigns & referral invites",
            "copy_link" to "Copy Link",
            "copy_content" to "Copy Pitch & Link",
            "share_native" to "Share via...",
            "campaign_links" to "Campaign Links & Offers",
            "share_content_preview" to "Share Content Preview",
            "direct_channels" to "Quick Share Channels",
            "link_copied_toast" to "Campaign link copied to clipboard!",
            "content_copied_toast" to "Full marketing message copied to clipboard!",
            "account_settings" to "Account & Settings",
            "audience_title" to "Global Audience & Reach",
            "audience_desc" to "Customer demographics and active regional markets",
            "sales_summary_title" to "Sales History & Summary",
            "sales_summary_subtitle" to "Localized Room SQLite sales ledger across worldwide markets",
            "gross_sales" to "Total Gross Sales",
            "total_orders" to "Total Orders",
            "avg_order_value" to "Avg Order Value",
            "active_markets" to "Active Markets",
            "filter_all" to "All Currencies",
            "search_placeholder" to "Search customer name or country...",
            "seed_sample_data" to "Seed Sample Sales",
            "clear_all_tx" to "Clear Ledger",
            "receipt_details" to "Sales Receipt",
            "delete_transaction" to "Delete Record",
            "status_completed" to "Settled",
            "export_csv" to "Export Ledger",
            "export_success" to "Sales ledger exported to clipboard!",
            "no_results_filter" to "No transactions found matching criteria.",
            "drilldown_title" to "Transaction Details",
            "back_to_summary" to "Back to Sales Summary",
            "fee_breakdown" to "Settlement & Fee Breakdown",
            "payment_method_info" to "Payment Instrument & Auth",
            "audit_timeline" to "Lifecycle Audit Trail",
            "customer_info" to "Customer & Market Origin",
            "net_payout" to "Net Merchant Payout",
            "order_details" to "Item & Plan Details",
            "copy_json" to "Copy JSON Record",
            "share_receipt" to "Share Receipt",
            "export_csv_modal_title" to "Export Sales Ledger to CSV",
            "export_csv_modal_desc" to "Generate an RFC 4180 compliant CSV file with localized amounts and fee breakdown for QuickBooks, Xero, or Excel.",
            "save_csv_file" to "Save CSV to Device",
            "share_csv_file" to "Share CSV File",
            "copy_csv_text" to "Copy Raw CSV Text",
            "csv_saved_success" to "CSV ledger successfully saved!",
            "csv_save_failed" to "Could not save CSV file.",
            "rfc_compliant" to "RFC 4180 • Multi-Currency Ledger",
            "for_accounting" to "External Accounting & Reconciliation",
            "barcode_scanner_title" to "Barcode & QR Scanner",
            "scan_barcode_desc" to "Point camera at product barcode or payment QR code",
            "scan_mode_tx" to "Transaction Entry",
            "scan_mode_payout" to "Payout Entry",
            "trigger_tx_entry" to "Record Transaction Entry",
            "trigger_payout_entry" to "Record Payout Entry",
            "load_to_terminal" to "Load into Terminal",
            "scanned_code" to "Scanned Code",
            "camera_permission_required" to "Camera Access Required",
            "camera_permission_desc" to "Grant camera permission to scan product barcodes and payout QR codes in real-time with Google ML Kit.",
            "grant_camera_permission" to "Enable Camera",
            "quick_scan_presets" to "Sample Barcodes & Presets",
            "entry_recorded_success" to "Ledger entry successfully recorded!",
            "payout_modal_title" to "Merchant Payout & Disbursement",
            "payout_bank_wire" to "Bank Wire Transfer",
            "payout_paypal" to "PayPal",
            "disburse_payout" to "Disburse Payout",
            "payout_destination" to "Payout Destination",
            "payout_amount" to "Payout Amount",
            "payout_fee" to "Processing Fee",
            "payout_net" to "Net Disbursement",
            "payout_success" to "Payout successfully disbursed!"
        ),
        AppLanguage.ESPANOL to mapOf(
            "app_title" to "GlobalMarket Pro",
            "hero_title" to "Venda globalmente, acepte pagos localmente",
            "hero_desc" to "Llegue a clientes de todo el mundo con opciones de pago localizadas y automatización de marketing.",
            "terminal_title" to "Terminal de Pago Global",
            "amount" to "Cantidad (USD)",
            "currency" to "Moneda de Destino",
            "pay_now" to "Pagar Ahora",
            "checkout_title" to "Completar Pago",
            "card_number" to "Número de Tarjeta",
            "expiry" to "Fecha de Vencimiento",
            "cvv" to "CVV",
            "card_holder" to "Nombre en la Tarjeta",
            "country" to "País",
            "pay_button" to "Pagar",
            "secure_payment" to "Pago seguro encriptado",
            "active_sub" to "Suscripción Activa",
            "renew_date" to "Próxima Renovación",
            "org_id" to "ID de la Organización",
            "analytics_title" to "Distribución de Ventas Globales",
            "sub_success" to "¡Pago Exitoso!",
            "sub_created" to "Suscripción creada correctamente.",
            "history_title" to "Historial de Transacciones",
            "no_transactions" to "Aún no hay transacciones.",
            "start_trial" to "Iniciar Prueba Gratis",
            "watch_demo" to "Ver Demo",
            "processing" to "Procesando transacción segura...",
            "share_marketing" to "Compartir Campaña de Marketing",
            "share_hub_title" to "Centro de Difusión de Marketing",
            "share_hub_subtitle" to "Distribuya enlaces de pago, promociones e invitaciones",
            "copy_link" to "Copiar Enlace",
            "copy_content" to "Copiar Mensaje y Enlace",
            "share_native" to "Compartir vía...",
            "campaign_links" to "Enlaces de Campaña y Ofertas",
            "share_content_preview" to "Vista Previa del Contenido",
            "direct_channels" to "Canales de Envío Rápido",
            "link_copied_toast" to "¡Enlace de campaña copiado al portapapeles!",
            "content_copied_toast" to "¡Mensaje de marketing copiado al portapapeles!",
            "account_settings" to "Cuenta y Configuración",
            "audience_title" to "Audiencia Global",
            "audience_desc" to "Demografía de clientes y mercados activos",
            "sales_summary_title" to "Historial y Resumen de Ventas",
            "sales_summary_subtitle" to "Libro mayor de Room SQLite con liquidaciones localizadas",
            "gross_sales" to "Ventas Brutas Totales",
            "total_orders" to "Total de Pedidos",
            "avg_order_value" to "Valor Promedio",
            "active_markets" to "Mercados Activos",
            "filter_all" to "Todas las Monedas",
            "search_placeholder" to "Buscar cliente o país...",
            "seed_sample_data" to "Generar Ventas Muestra",
            "clear_all_tx" to "Limpiar Historial",
            "receipt_details" to "Recibo de Venta",
            "delete_transaction" to "Eliminar Registro",
            "status_completed" to "Liquidado",
            "export_csv" to "Exportar Libro",
            "export_success" to "¡Libro de ventas copiado al portapapeles!",
            "no_results_filter" to "No se encontraron transacciones.",
            "drilldown_title" to "Detalles de Transacción",
            "back_to_summary" to "Volver al Resumen",
            "fee_breakdown" to "Desglose de Tarifas y Liquidación",
            "payment_method_info" to "Método de Pago y Autenticación",
            "audit_timeline" to "Auditoría del Ciclo de Vida",
            "customer_info" to "Cliente y Origen del Mercado",
            "net_payout" to "Pago Neto al Comerciante",
            "order_details" to "Detalles del Pedido y Plan",
            "copy_json" to "Copiar Registro JSON",
            "share_receipt" to "Compartir Recibo",
            "export_csv_modal_title" to "Exportar Libro de Ventas a CSV",
            "export_csv_modal_desc" to "Genere un archivo CSV compatible con RFC 4180 con montos localizados y desglose de tarifas para QuickBooks, Xero o Excel.",
            "save_csv_file" to "Guardar CSV en Dispositivo",
            "share_csv_file" to "Compartir Archivo CSV",
            "copy_csv_text" to "Copiar Texto CSV",
            "csv_saved_success" to "¡Libro CSV guardado exitosamente!",
            "csv_save_failed" to "No se pudo guardar el archivo CSV.",
            "rfc_compliant" to "RFC 4180 • Libro Multidivisa",
            "for_accounting" to "Contabilidad Externa y Conciliación",
            "payout_modal_title" to "Desembolso y Pagos a Comerciantes",
            "payout_bank_wire" to "Transferencia Bancaria",
            "payout_paypal" to "PayPal",
            "disburse_payout" to "Desembolsar Pago",
            "payout_destination" to "Destino del Pago",
            "payout_amount" to "Monto a Desembolsar",
            "payout_fee" to "Tarifa de Procesamiento",
            "payout_net" to "Desembolso Neto",
            "payout_success" to "¡Pago desembolsado exitosamente!"
        ),
        AppLanguage.FRANCAIS to mapOf(
            "app_title" to "GlobalMarket Pro",
            "hero_title" to "Vendez globalement, acceptez localement",
            "hero_desc" to "Touchez des clients du monde entier avec des options de paiement localisées et l'automatisation du marketing.",
            "terminal_title" to "Terminal de Paiement Global",
            "amount" to "Montant (USD)",
            "currency" to "Devise Cible",
            "pay_now" to "Payer Maintenant",
            "checkout_title" to "Finaliser le Paiement",
            "card_number" to "Numéro de Carte",
            "expiry" to "Date d'Expiration",
            "cvv" to "CVV",
            "card_holder" to "Nom sur la Carte",
            "country" to "Pays",
            "pay_button" to "Payer",
            "secure_payment" to "Paiement sécurisé crypté",
            "active_sub" to "Abonnement Actif",
            "renew_date" to "Prochain Renouvellement",
            "org_id" to "ID de l'Organisation",
            "analytics_title" to "Distribution des Ventes",
            "sub_success" to "Paiement Réussi!",
            "sub_created" to "Abonnement créé avec succès.",
            "history_title" to "Historique des Transactions",
            "no_transactions" to "Aucune transaction pour le moment.",
            "start_trial" to "Essai Gratuit",
            "watch_demo" to "Voir la Démo",
            "processing" to "Traitement de la transaction sécurisée...",
            "share_marketing" to "Partager la Campagne Marketing",
            "share_hub_title" to "Centre de Partage Marketing",
            "share_hub_subtitle" to "Diffusez vos liens de paiement, promos et invitations",
            "copy_link" to "Copier le Lien",
            "copy_content" to "Copier le Message & Lien",
            "share_native" to "Partager via...",
            "campaign_links" to "Liens de Campagne & Offres",
            "share_content_preview" to "Aperçu du Contenu Partagé",
            "direct_channels" to "Canaux de Partage Direct",
            "link_copied_toast" to "Lien de campagne copié dans le presse-papiers!",
            "content_copied_toast" to "Message marketing complet copié!",
            "account_settings" to "Compte et Paramètres",
            "audience_title" to "Audience Mondiale",
            "audience_desc" to "Données démographiques des clients",
            "sales_summary_title" to "Historique et Résumé des Ventes",
            "sales_summary_subtitle" to "Grand livre Room SQLite avec règlements localisés",
            "gross_sales" to "Ventes Brutes Totales",
            "total_orders" to "Commandes Totales",
            "avg_order_value" to "Panier Moyen",
            "active_markets" to "Marchés Actifs",
            "filter_all" to "Toutes Devises",
            "search_placeholder" to "Rechercher client ou pays...",
            "seed_sample_data" to "Générer Ventes Exemples",
            "clear_all_tx" to "Effacer le Grand Livre",
            "receipt_details" to "Reçu de Vente",
            "delete_transaction" to "Supprimer",
            "status_completed" to "Réglé",
            "export_csv" to "Exporter le Livre",
            "export_success" to "Grand livre copié dans le presse-papiers!",
            "no_results_filter" to "Aucune transaction correspondante.",
            "drilldown_title" to "Détails de la Transaction",
            "back_to_summary" to "Retour au Résumé",
            "fee_breakdown" to "Détail du Règlement et Frais",
            "payment_method_info" to "Moyen de Paiement & Sécurité",
            "audit_timeline" to "Audit du Cycle de Vie",
            "customer_info" to "Client & Marché d'Origine",
            "net_payout" to "Paiement Net Marchand",
            "order_details" to "Détails de l'Article et Plan",
            "copy_json" to "Copier le JSON",
            "share_receipt" to "Partager le Reçu",
            "export_csv_modal_title" to "Exporter le Grand Livre en CSV",
            "export_csv_modal_desc" to "Générez un fichier CSV conforme à la RFC 4180 avec montants localisés et détail des frais pour QuickBooks, Xero ou Excel.",
            "save_csv_file" to "Enregistrer le CSV sur l'appareil",
            "share_csv_file" to "Partager le Fichier CSV",
            "copy_csv_text" to "Copier le Texte CSV",
            "csv_saved_success" to "Grand livre CSV enregistré avec succès !",
            "csv_save_failed" to "Impossible d'enregistrer le fichier CSV.",
            "rfc_compliant" to "RFC 4180 • Livre Multi-Devises",
            "for_accounting" to "Comptabilité Externe & Rapprochement",
            "payout_modal_title" to "Paiement et Versement Marchand",
            "payout_bank_wire" to "Virement Bancaire",
            "payout_paypal" to "PayPal",
            "disburse_payout" to "Effectuer le Versement",
            "payout_destination" to "Destination du Versement",
            "payout_amount" to "Montant du Versement",
            "payout_fee" to "Frais de Traitement",
            "payout_net" to "Versement Net",
            "payout_success" to "Versement effectué avec succès !"
        ),
        AppLanguage.DEUTSCH to mapOf(
            "app_title" to "GlobalMarket Pro",
            "hero_title" to "Global verkaufen, lokal kassieren",
            "hero_desc" to "Erreichen Sie Kunden weltweit mit lokalisierten Zahlungsoptionen und Marketingautomatisierung.",
            "terminal_title" to "Globales Zahlungsterminal",
            "amount" to "Betrag (USD)",
            "currency" to "Zielwährung",
            "pay_now" to "Jetzt Bezahlen",
            "checkout_title" to "Zahlung Abschließen",
            "card_number" to "Kartennummer",
            "expiry" to "Ablaufdatum",
            "cvv" to "CVV",
            "card_holder" to "Name auf der Karte",
            "country" to "Land",
            "pay_button" to "Bezahlen",
            "secure_payment" to "Sichere verschlüsselte Zahlung",
            "active_sub" to "Aktives Abonnement",
            "renew_date" to "Nächste Verlängerung",
            "org_id" to "Organisations-ID",
            "analytics_title" to "Globale Verkaufsverteilung",
            "sub_success" to "Zahlung Erfolgreich!",
            "sub_created" to "Abonnement erfolgreich erstellt.",
            "history_title" to "Transaktionsverlauf",
            "no_transactions" to "Noch keine Transaktionen vorhanden.",
            "start_trial" to "Kostenlose Testversion",
            "watch_demo" to "Demo Anschauen",
            "processing" to "Sichere Transaktion wird verarbeitet...",
            "share_marketing" to "Marketing-Kampagne Teilen",
            "share_hub_title" to "Marketing- und Wachstums-Share-Hub",
            "share_hub_subtitle" to "Zahlungslinks, Promo-Aktionen und Partner-Einladungen teilen",
            "copy_link" to "Link Kopieren",
            "copy_content" to "Text & Link Kopieren",
            "share_native" to "Teilen über...",
            "campaign_links" to "Kampagnen-Links & Angebote",
            "share_content_preview" to "Vorschau des Inhalts",
            "direct_channels" to "Direkte Sharing-Kanäle",
            "link_copied_toast" to "Kampagnen-Link in die Zwischenablage kopiert!",
            "content_copied_toast" to "Komplette Marketing-Botschaft kopiert!",
            "account_settings" to "Konto & Einstellungen",
            "audience_title" to "Globale Zielgruppe",
            "audience_desc" to "Kundendemografie und aktive regionale Märkte",
            "sales_summary_title" to "Verkaufshistorie & Zusammenfassung",
            "sales_summary_subtitle" to "Room SQLite-Hauptbuch mit lokalisierten Abrechnungen",
            "gross_sales" to "Bruttoumsatz Gesamt",
            "total_orders" to "Bestellungen Gesamt",
            "avg_order_value" to "Durchschnittsbestellung",
            "active_markets" to "Aktive Märkte",
            "filter_all" to "Alle Währungen",
            "search_placeholder" to "Kunde oder Land suchen...",
            "seed_sample_data" to "Beispieldaten Erstellen",
            "clear_all_tx" to "Hauptbuch Leeren",
            "receipt_details" to "Verkaufsbeleg",
            "delete_transaction" to "Eintrag Löschen",
            "status_completed" to "Abgerechnet",
            "export_csv" to "Hauptbuch Exportieren",
            "export_success" to "Verkaufsdaten in Zwischenablage kopiert!",
            "no_results_filter" to "Keine passenden Transaktionen gefunden.",
            "drilldown_title" to "Transaktionsdetails",
            "back_to_summary" to "Zurück zur Übersicht",
            "fee_breakdown" to "Abrechnung & Gebührenaufstellung",
            "payment_method_info" to "Zahlungsmittel & Authentifizierung",
            "audit_timeline" to "Ereignis-Audit-Trail",
            "customer_info" to "Kunde & Herkunftsmarkt",
            "net_payout" to "Netto-Händlerauszahlung",
            "order_details" to "Bestell- & Tarifdetails",
            "copy_json" to "JSON-Datensatz Kopieren",
            "share_receipt" to "Beleg Teilen",
            "export_csv_modal_title" to "Verkaufs-Hauptbuch als CSV Exportieren",
            "export_csv_modal_desc" to "Erstellen Sie eine RFC 4180-konforme CSV-Datei mit lokalisierten Beträgen und Gebührenaufstellung für QuickBooks, Xero oder Excel.",
            "save_csv_file" to "CSV auf Gerät Speichern",
            "share_csv_file" to "CSV-Datei Teilen",
            "copy_csv_text" to "CSV-Text Kopieren",
            "csv_saved_success" to "CSV-Hauptbuch erfolgreich gespeichert!",
            "csv_save_failed" to "CSV-Datei konnte nicht gespeichert werden.",
            "rfc_compliant" to "RFC 4180 • Mehrwährungs-Buchhaltung",
            "for_accounting" to "Externe Buchhaltung & Abstimmung",
            "payout_modal_title" to "Händlerauszahlung & Überweisung",
            "payout_bank_wire" to "Banküberweisung",
            "payout_paypal" to "PayPal",
            "disburse_payout" to "Auszahlung Veranlassen",
            "payout_destination" to "Auszahlungsziel",
            "payout_amount" to "Auszahlungsbetrag",
            "payout_fee" to "Bearbeitungsgebühr",
            "payout_net" to "Nettoauszahlung",
            "payout_success" to "Auszahlung erfolgreich veranlasst!"
        ),
        AppLanguage.CHINESE to mapOf(
            "app_title" to "GlobalMarket Pro",
            "hero_title" to "全球销售，本地收款",
            "hero_desc" to "利用本地化支付方案和营销自动化，触达全球每一位客户。",
            "terminal_title" to "全球支付终端",
            "amount" to "金额 (美元)",
            "currency" to "目标货币",
            "pay_now" to "立即支付",
            "checkout_title" to "完成支付",
            "card_number" to "卡号",
            "expiry" to "有效期",
            "cvv" to "安全码",
            "card_holder" to "持卡人姓名",
            "country" to "国家/地区",
            "pay_button" to "支付",
            "secure_payment" to "安全加密支付",
            "active_sub" to "生效中订阅",
            "renew_date" to "下期扣款日",
            "org_id" to "机构识别码",
            "analytics_title" to "全球销售分布图",
            "sub_success" to "支付成功！",
            "sub_created" to "您的全球商业订阅已成功激活。",
            "history_title" to "交易历史纪录",
            "no_transactions" to "暂无历史交易流水。",
            "start_trial" to "开始免费体验",
            "watch_demo" to "观看演示视频",
            "processing" to "正在进行安全金融级交易处理...",
            "share_marketing" to "分享营销活动推广",
            "share_hub_title" to "全球营销与增长分享中心",
            "share_hub_subtitle" to "快速分发商户收款链接、专属优惠码与分销邀请",
            "copy_link" to "复制链接",
            "copy_content" to "复制文案及链接",
            "share_native" to "系统分享...",
            "campaign_links" to "营销活动与推广链接",
            "share_content_preview" to "分享文案预览",
            "direct_channels" to "一键分发渠道",
            "link_copied_toast" to "营销推广链接已成功复制到剪贴板！",
            "content_copied_toast" to "完整营销文案与链接已复制！",
            "account_settings" to "账户与设置",
            "audience_title" to "全球受众与客群",
            "audience_desc" to "客户地域分布与活跃海外市场",
            "sales_summary_title" to "销售历史与汇总账簿",
            "sales_summary_subtitle" to "基于 Room SQLite 本地加密存储的全球多币种交易流水",
            "gross_sales" to "累计总销售额",
            "total_orders" to "总订单数",
            "avg_order_value" to "平均客单价",
            "active_markets" to "活跃结算市场",
            "filter_all" to "全部结算币种",
            "search_placeholder" to "搜索客户姓名或结算国家...",
            "seed_sample_data" to "生成示例销售流水",
            "clear_all_tx" to "清空销售账簿",
            "receipt_details" to "销售电子凭证",
            "delete_transaction" to "删除此笔流水",
            "status_completed" to "已清算结算",
            "export_csv" to "导出交易数据",
            "export_success" to "销售流水账簿已成功复制到剪贴板！",
            "no_results_filter" to "未查询到符合条件的交易记录。",
            "drilldown_title" to "交易详细信息",
            "back_to_summary" to "返回销售概览",
            "fee_breakdown" to "结算及费用明细",
            "payment_method_info" to "支付工具与安全认证",
            "audit_timeline" to "交易生命周期审计",
            "customer_info" to "客户与市场信息",
            "net_payout" to "商户净结算款项",
            "order_details" to "订购商品与套餐规格",
            "copy_json" to "复制 JSON 报文",
            "share_receipt" to "分享电子凭证",
            "export_csv_modal_title" to "导出销售账簿为 CSV 文件",
            "export_csv_modal_desc" to "生成符合 RFC 4180 标准的 CSV 文件，包含本地化金额及费用明细，适用于 QuickBooks、Xero 或 Excel。",
            "save_csv_file" to "保存 CSV 文件到设备",
            "share_csv_file" to "分享 CSV 文件",
            "copy_csv_text" to "复制 CSV 原始文本",
            "csv_saved_success" to "CSV 销售账簿已成功保存！",
            "csv_save_failed" to "无法保存 CSV 文件。",
            "rfc_compliant" to "RFC 4180 • 多币种对账账簿",
            "for_accounting" to "外部财务核算与对账审计",
            "payout_modal_title" to "商户结算与款项发放",
            "payout_bank_wire" to "银行电汇",
            "payout_paypal" to "PayPal",
            "disburse_payout" to "发放款项",
            "payout_destination" to "收款账户",
            "payout_amount" to "发放金额",
            "payout_fee" to "手续费",
            "payout_net" to "净到账金额",
            "payout_success" to "款项已成功发放！"
        )
    )

    val currencies = listOf(
        CurrencyInfo("USD", "$", 1.0, "https://flagcdn.com/w20/us.png", "United States", "🇺🇸", "Americas"),
        CurrencyInfo("EUR", "€", 0.92, "https://flagcdn.com/w20/eu.png", "Germany", "🇪🇺", "Europe"),
        CurrencyInfo("GBP", "£", 0.78, "https://flagcdn.com/w20/gb.png", "United Kingdom", "🇬🇧", "Europe"),
        CurrencyInfo("JPY", "¥", 155.20, "https://flagcdn.com/w20/jp.png", "Japan", "🇯🇵", "Asia-Pacific"),
        CurrencyInfo("CNY", "¥", 7.25, "https://flagcdn.com/w20/cn.png", "China", "🇨🇳", "Asia-Pacific"),
        CurrencyInfo("CAD", "CA$", 1.37, "https://flagcdn.com/w20/ca.png", "Canada", "🇨🇦", "Americas"),
        CurrencyInfo("AUD", "A$", 1.52, "https://flagcdn.com/w20/au.png", "Australia", "🇦🇺", "Asia-Pacific"),
        CurrencyInfo("CHF", "CHF", 0.90, "https://flagcdn.com/w20/ch.png", "Switzerland", "🇨🇭", "Europe"),
        CurrencyInfo("SGD", "S$", 1.34, "https://flagcdn.com/w20/sg.png", "Singapore", "🇸🇬", "Asia-Pacific"),
        CurrencyInfo("INR", "₹", 83.50, "https://flagcdn.com/w20/in.png", "India", "🇮🇳", "Asia-Pacific"),
        CurrencyInfo("BRL", "R$", 5.45, "https://flagcdn.com/w20/br.png", "Brazil", "🇧🇷", "Americas"),
        CurrencyInfo("MXN", "Mex$", 18.20, "https://flagcdn.com/w20/mx.png", "Mexico", "🇲🇽", "Americas")
    )

    val allStripeCurrencyCoins: List<StripeCurrencyCoin> = StripeCurrencyCatalog.allStripeCurrencies
    val supportedStripeCurrencies: List<Currency> = currencyRepository.getSupportedStripeCurrencies()

    fun filterSimulatorCurrencies(
        query: String = "",
        regionFilter: String = "All"
    ): List<Currency> = currencyRepository.filterCurrencies(query = query, regionFilter = regionFilter)

    fun findAnyCurrencyInfo(currencyCode: String): CurrencyInfo {
        val clean = currencyCode.trim().uppercase()
        currencies.find { it.code.equals(clean, ignoreCase = true) }?.let { return it }
        val coin = StripeCurrencyCatalog.findByCode(clean)
        if (coin != null) {
            val liveRate = _liveRateMap.value[coin.code] ?: coin.approximateUsdRate
            return CurrencyInfo(
                code = coin.code,
                symbol = coin.symbol,
                exchangeRate = liveRate,
                flagUrl = "",
                defaultCountry = coin.defaultCountry,
                flagEmoji = coin.flagEmoji,
                region = coin.region.displayName
            )
        }
        return _selectedCurrency.value
    }

    // Marketing Campaign Presets (uses glaba:// custom scheme so links open in-app without DNS_PROBE_FINISHED_NXDOMAIN)
    val marketingCampaigns = listOf(
        MarketingCampaign(
            id = "storefront_checkout",
            title = "Global Checkout Link",
            tag = "STOREFRONT",
            promoCode = "GLOBAL15",
            discountPercent = 15,
            shortUrl = "glaba://glaba.pro/pay?m=org_6RsNhnGbSQ3s7rFPAoYfQjA&c=EUR&code=GLOBAL15",
            shareMessage = "🌍 Accept payments worldwide in EUR, GBP, USD, JPY & CNY with Glaba Pro! Use promo code GLOBAL15 for 15% off checkout: glaba://glaba.pro/pay?m=org_6RsNhnGbSQ3s7rFPAoYfQjA&c=EUR&code=GLOBAL15"
        ),
        MarketingCampaign(
            id = "partner_referral",
            title = "Merchant Partner Invite",
            tag = "AFFILIATE",
            promoCode = "PARTNER25",
            discountPercent = 25,
            shortUrl = "glaba://glaba.pro/join/JPWESTERVELD?deal=PARTNER25",
            shareMessage = "💼 Join Glaba Pro Global Marketing Platform! Start accepting local currencies with instant FX conversion. Use partner code PARTNER25 for 25% off fees: glaba://glaba.pro/join/JPWESTERVELD?deal=PARTNER25"
        ),
        MarketingCampaign(
            id = "summer_fx_deal",
            title = "Summer FX Flash Campaign",
            tag = "FLASH DEAL",
            promoCode = "SUMMER2026",
            discountPercent = 20,
            shortUrl = "glaba://glaba.pro/deals/summer?ref=org_6RsNhnGbSQ3s7rFPAoYfQjA",
            shareMessage = "🔥 Boost your international conversions today! Glaba Pro provides zero-friction global checkout. Claim your 20% discount now with code SUMMER2026: glaba://glaba.pro/deals/summer?ref=org_6RsNhnGbSQ3s7rFPAoYfQjA"
        )
    )

    // UI States
    private val _selectedLanguage = MutableStateFlow(AppLanguage.ENGLISH)
    val selectedLanguage = _selectedLanguage.asStateFlow()

    private val _selectedCurrency = MutableStateFlow(currencies[1]) // Default target: EUR
    val selectedCurrency = _selectedCurrency.asStateFlow()

    // Payment Simulator & Live FX Engine State
    private val _isRateRefreshing = MutableStateFlow(false)
    val isRateRefreshing: StateFlow<Boolean> = _isRateRefreshing.asStateFlow()

    private val _lastRateRefreshTimestamp = MutableStateFlow(System.currentTimeMillis())
    val lastRateRefreshTimestamp: StateFlow<Long> = _lastRateRefreshTimestamp.asStateFlow()

    private val _liveRateMap = MutableStateFlow<Map<String, Double>>(
        StripeCurrencyCatalog.allStripeCurrencies.associate { it.code to it.approximateUsdRate } +
            currencies.associate { it.code to it.exchangeRate }
    )
    val liveRateMap: StateFlow<Map<String, Double>> = _liveRateMap.asStateFlow()

    private val _rateChangePercents = MutableStateFlow<Map<String, Double>>(
        StripeCurrencyCatalog.allStripeCurrencies.associate { it.code to 0.0 }
    )
    val rateChangePercents: StateFlow<Map<String, Double>> = _rateChangePercents.asStateFlow()

    private val _selectedPaymentRail = MutableStateFlow<LocalPaymentRail?>(null)
    val selectedPaymentRail: StateFlow<LocalPaymentRail?> = _selectedPaymentRail.asStateFlow()

    private val _isSimulatorModalOpen = MutableStateFlow(false)
    val isSimulatorModalOpen: StateFlow<Boolean> = _isSimulatorModalOpen.asStateFlow()

    private val _isCurrencyConverterModalOpen = MutableStateFlow(false)
    val isCurrencyConverterModalOpen: StateFlow<Boolean> = _isCurrencyConverterModalOpen.asStateFlow()

    private val _fxApiIsLive = MutableStateFlow<Boolean?>(null)
    val fxApiIsLive: StateFlow<Boolean?> = _fxApiIsLive.asStateFlow()

    private val _simulatorDisplayCurrencyCode = MutableStateFlow("EUR")
    val simulatorDisplayCurrencyCode: StateFlow<String> = _simulatorDisplayCurrencyCode.asStateFlow()

    fun setSimulatorDisplayCurrencyCode(currencyCode: String) {
        val clean = currencyCode.trim().uppercase(java.util.Locale.US)
        if (clean.isNotBlank()) {
            _simulatorDisplayCurrencyCode.value = clean
        }
    }

    fun toggleSimulatorDisplayCurrency() {
        val current = _simulatorDisplayCurrencyCode.value
        val targetLocal = _selectedCurrency.value.code.takeIf { it != "USD" } ?: "EUR"
        _simulatorDisplayCurrencyCode.value = if (current == "USD") targetLocal else "USD"
    }

    fun openCurrencyConverterModal() {
        _isCurrencyConverterModalOpen.value = true
    }

    fun closeCurrencyConverterModal() {
        _isCurrencyConverterModalOpen.value = false
    }

    // =====================================================
    // ENTERPRISE SUITE: GEMINI AI COPILOT, 3D SCENE & SQL LEDGER
    // =====================================================
    private val _isEnterpriseAiChatOpen = MutableStateFlow(false)
    val isEnterpriseAiChatOpen: StateFlow<Boolean> = _isEnterpriseAiChatOpen.asStateFlow()

    private val _isEnterprise3dShowcaseOpen = MutableStateFlow(false)
    val isEnterprise3dShowcaseOpen: StateFlow<Boolean> = _isEnterprise3dShowcaseOpen.asStateFlow()

    private val _isEnterpriseSqlInspectorOpen = MutableStateFlow(false)
    val isEnterpriseSqlInspectorOpen: StateFlow<Boolean> = _isEnterpriseSqlInspectorOpen.asStateFlow()

    private val _selectedAiRole = MutableStateFlow(EnterpriseAiRole.TREASURY_STRATEGIST)
    val selectedAiRole: StateFlow<EnterpriseAiRole> = _selectedAiRole.asStateFlow()

    private val _enterpriseChatUiState = MutableStateFlow<EnterpriseChatUiState>(EnterpriseChatUiState.Idle)
    val enterpriseChatUiState: StateFlow<EnterpriseChatUiState> = _enterpriseChatUiState.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val enterpriseChatMessages: StateFlow<List<EnterpriseChatMessageEntity>> = _selectedAiRole
        .flatMapLatest { role -> repository.observeEnterpriseChatMessagesForRole(role.roleKey) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val enterpriseChatTotalCount: StateFlow<Int> = repository.enterpriseChatMessageCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val simulatedPayments: StateFlow<List<SimulatedPaymentEntity>> =
        repository.allSimulatedPayments
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val simulatedPaymentCount: StateFlow<Int> =
        repository.simulatedPaymentCount
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val totalSimulatedVolumeUsd: StateFlow<Double?> =
        repository.totalSimulatedVolumeUsd
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

    private var activeAiInferenceJob: Job? = null

    fun openEnterpriseAiChat() {
        _isEnterpriseAiChatOpen.value = true
        analyticsLogger.logEvent(
            "enterprise_ai_copilot_opened",
            mapOf("role" to _selectedAiRole.value.roleKey, "model_id" to _selectedAiRole.value.modelId)
        )
    }

    fun closeEnterpriseAiChat() {
        _isEnterpriseAiChatOpen.value = false
    }

    fun openEnterprise3dShowcase() {
        _isEnterprise3dShowcaseOpen.value = true
        analyticsLogger.logEvent(
            "enterprise_3d_scene_opened",
            mapOf("currency_code" to _selectedCurrency.value.code)
        )
    }

    fun closeEnterprise3dShowcase() {
        _isEnterprise3dShowcaseOpen.value = false
    }

    fun openEnterpriseSqlInspector() {
        _isEnterpriseSqlInspectorOpen.value = true
        analyticsLogger.logEvent(
            "enterprise_sql_inspector_opened",
            mapOf("total_sales_count" to totalSalesCount.value)
        )
    }

    fun closeEnterpriseSqlInspector() {
        _isEnterpriseSqlInspectorOpen.value = false
    }

    fun selectEnterpriseAiRole(role: EnterpriseAiRole) {
        if (_selectedAiRole.value != role) {
            activeAiInferenceJob?.cancel()
            _enterpriseChatUiState.value = EnterpriseChatUiState.Idle
            _selectedAiRole.value = role
            analyticsLogger.logEvent(
                "enterprise_ai_role_selected",
                mapOf("role" to role.roleKey, "model_id" to role.modelId)
            )
        }
    }

    fun dismissEnterpriseAiError() {
        if (_enterpriseChatUiState.value is EnterpriseChatUiState.Error) {
            _enterpriseChatUiState.value = EnterpriseChatUiState.Idle
        }
    }

    fun clearEnterpriseAiRoleHistory() {
        val role = _selectedAiRole.value
        activeAiInferenceJob?.cancel()
        _enterpriseChatUiState.value = EnterpriseChatUiState.Idle
        viewModelScope.launch {
            repository.clearEnterpriseChatForRole(role.roleKey)
        }
    }

    private fun buildLiveEnterpriseTelemetrySummary(): String {
        val curr = _selectedCurrency.value
        val rate = _liveRateMap.value[curr.code] ?: curr.exchangeRate
        val rail = _selectedPaymentRail.value?.name ?: "Default Card Rail"
        val cartQty = _terminalCartItems.value.sumOf { it.quantity }
        val cartSubtotalUsd = _terminalCartItems.value.sumOf { it.lineSubtotalUsd }
        val salesCnt = totalSalesCount.value
        val salesUsd = totalSalesInUsd.value ?: 0.0
        val invCnt = inventoryProducts.value.size
        val payoutCnt = totalPayoutWireCount.value
        val cloudConnected = firestoreRepository != null
        return "Active Currency=${curr.code} (rate=$rate vs USD), Payment Rail=$rail, " +
            "Terminal Input USD=${_amountUsd.value}, Cart SKUs=$cartQty ($${String.format(java.util.Locale.US, "%.2f", cartSubtotalUsd)}), " +
            "Room Inventory SKUs=$invCnt, Settled Sales Count=$salesCnt ($${String.format(java.util.Locale.US, "%.2f", salesUsd)}), " +
            "Payout Wires=$payoutCnt, Cloud Firestore Sync=${if (cloudConnected) "CONNECTED" else "LOCAL_ONLY"}"
    }

    fun sendEnterpriseAiPrompt(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty()) return

        val role = _selectedAiRole.value
        val priorHistory = enterpriseChatMessages.value
        val telemetry = buildLiveEnterpriseTelemetrySummary()

        activeAiInferenceJob?.cancel()
        activeAiInferenceJob = viewModelScope.launch {
            repository.insertEnterpriseChatMessage(
                EnterpriseChatMessageEntity(
                    roleKey = role.roleKey,
                    senderRole = "user",
                    modelName = role.modelId,
                    messageText = prompt
                )
            )
            analyticsLogger.logEvent(
                "enterprise_ai_prompt_sent",
                mapOf("role" to role.roleKey, "model_id" to role.modelId)
            )

            _enterpriseChatUiState.value = EnterpriseChatUiState.Loading
            val accumulated = StringBuilder()

            try {
                withTimeout(60_000L) {
                    enterpriseAiRepository.streamReply(
                        role = role,
                        history = priorHistory,
                        userPrompt = prompt,
                        liveContextSummary = telemetry
                    ).collect { chunk ->
                        accumulated.append(chunk)
                        _enterpriseChatUiState.value = EnterpriseChatUiState.Streaming(accumulated.toString())
                    }
                }

                val finalReply = accumulated.toString().trim()
                if (finalReply.isNotEmpty()) {
                    repository.insertEnterpriseChatMessage(
                        EnterpriseChatMessageEntity(
                            roleKey = role.roleKey,
                            senderRole = "model",
                            modelName = role.modelId,
                            messageText = finalReply
                        )
                    )
                    _enterpriseChatUiState.value = EnterpriseChatUiState.Idle
                    analyticsLogger.logEvent(
                        "enterprise_ai_reply_received",
                        mapOf("role" to role.roleKey, "model_id" to role.modelId, "char_count" to finalReply.length)
                    )
                } else {
                    _enterpriseChatUiState.value =
                        EnterpriseChatUiState.Error("Gemini returned an empty response. Please try rephrasing your question.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e("EnterpriseAi", "Firebase AI Logic inference timed out", e)
                _enterpriseChatUiState.value =
                    EnterpriseChatUiState.Error("Gemini request timed out after 60 seconds. Please check connectivity and try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("EnterpriseAi", "Firebase AI Logic inference failed", e)
                _enterpriseChatUiState.value = EnterpriseChatUiState.Error(
                    e.localizedMessage ?: "Firebase AI Logic request failed. Verify App Check & billing status."
                )
            }
        }
    }

    // =====================================================
    // 12 DUTCH ENTERPRISE DEPARTMENT WORKFLOWS (GEMINI AI)
    // =====================================================
    private val _isDepartmentWorkflowsOpen = MutableStateFlow(false)
    val isDepartmentWorkflowsOpen: StateFlow<Boolean> = _isDepartmentWorkflowsOpen.asStateFlow()

    private val _selectedDepartment = MutableStateFlow(DepartmentWorkflowType.IT_SUPPORT)
    val selectedDepartment: StateFlow<DepartmentWorkflowType> = _selectedDepartment.asStateFlow()

    private val _departmentAnalysisUiState =
        MutableStateFlow<DepartmentAnalysisUiState>(DepartmentAnalysisUiState.Idle)
    val departmentAnalysisUiState: StateFlow<DepartmentAnalysisUiState> =
        _departmentAnalysisUiState.asStateFlow()

    private val _departmentHistory = MutableStateFlow<List<DepartmentAssessmentResult>>(emptyList())
    val departmentHistory: StateFlow<List<DepartmentAssessmentResult>> =
        _departmentHistory.asStateFlow()

    private var activeDepartmentJob: Job? = null

    fun openDepartmentWorkflows(initialDepartment: DepartmentWorkflowType? = null) {
        if (initialDepartment != null) {
            selectDepartment(initialDepartment)
        }
        _isDepartmentWorkflowsOpen.value = true
        analyticsLogger.logEvent(
            "department_workflows_opened",
            mapOf("department" to _selectedDepartment.value.departmentId)
        )
    }

    fun closeDepartmentWorkflows() {
        _isDepartmentWorkflowsOpen.value = false
    }

    fun selectDepartment(department: DepartmentWorkflowType) {
        if (_selectedDepartment.value != department) {
            activeDepartmentJob?.cancel()
            _selectedDepartment.value = department
            _departmentAnalysisUiState.value = DepartmentAnalysisUiState.Idle
            analyticsLogger.logEvent(
                "department_workflow_selected",
                mapOf("department" to department.departmentId, "model_id" to department.modelId)
            )
        }
    }

    fun dismissDepartmentError() {
        if (_departmentAnalysisUiState.value is DepartmentAnalysisUiState.Error) {
            _departmentAnalysisUiState.value = DepartmentAnalysisUiState.Idle
        }
    }

    fun analyzeDepartmentCase(rawInput: String) {
        val cleaned = rawInput.trim()
        if (cleaned.isEmpty()) {
            _departmentAnalysisUiState.value =
                DepartmentAnalysisUiState.Error("Voer eerst een aanvraag, ticket of vraag in om te beoordelen.")
            return
        }

        val department = _selectedDepartment.value
        activeDepartmentJob?.cancel()
        activeDepartmentJob = viewModelScope.launch {
            _departmentAnalysisUiState.value = DepartmentAnalysisUiState.Loading
            analyticsLogger.logEvent(
                "department_analysis_started",
                mapOf("department" to department.departmentId, "model_id" to department.modelId)
            )
            try {
                val result = withTimeout(60_000L) {
                    departmentAiAnalyzer.analyze(department = department, userInput = cleaned)
                }
                _departmentAnalysisUiState.value = DepartmentAnalysisUiState.Success(result)
                _departmentHistory.value = listOf(result) + _departmentHistory.value.take(19)
                analyticsLogger.logEvent(
                    "department_analysis_succeeded",
                    mapOf("department" to department.departmentId, "status" to result.statusBeoordeling)
                )
            } catch (e: TimeoutCancellationException) {
                Log.e("DepartmentWorkflows", "Firebase AI analysis timed out", e)
                _departmentAnalysisUiState.value = DepartmentAnalysisUiState.Error(
                    "Beoordeling via Gemini AI duurde langer dan 60 seconden. Probeer het opnieuw."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("DepartmentWorkflows", "Firebase AI analysis failed", e)
                _departmentAnalysisUiState.value = DepartmentAnalysisUiState.Error(
                    e.localizedMessage ?: "Firebase AI Logic analyse mislukt. Controleer App Check en netwerkverbinding."
                )
            }
        }
    }

    fun continueDepartmentInCopilot(
        department: DepartmentWorkflowType,
        followUpContext: String? = null
    ) {
        val targetRole = EnterpriseAiRole.values().firstOrNull {
            it.roleKey == department.linkedAiRoleName
        } ?: EnterpriseAiRole.TREASURY_STRATEGIST
        selectEnterpriseAiRole(targetRole)
        _isDepartmentWorkflowsOpen.value = false
        openEnterpriseAiChat()
        if (!followUpContext.isNullOrBlank()) {
            sendEnterpriseAiPrompt(followUpContext)
        }
    }

    // =====================================================
    // AIRCARD STUDIO & STRIPEHOST DIAGNOSTICS / REPAIR
    // =====================================================
    private val stripeHostRepairService: StripeHostRepairService by lazy {
        StripeHostRepairService(stripePayoutGateway)
    }

    private val _isAirCardStudioOpen = MutableStateFlow(false)
    val isAirCardStudioOpen: StateFlow<Boolean> = _isAirCardStudioOpen.asStateFlow()

    private val _airCardInitialTab = MutableStateFlow(0)
    val airCardInitialTab: StateFlow<Int> = _airCardInitialTab.asStateFlow()

    private val _airCardProfiles = MutableStateFlow(AirCardSkinEngine.defaultProfiles)
    val airCardProfiles: StateFlow<List<AirCardSkinEngine.SavedAirCardProfile>> = _airCardProfiles.asStateFlow()

    private val _selectedAirCardProfileId = MutableStateFlow(AirCardSkinEngine.defaultProfiles.first().id)
    val selectedAirCardProfileId: StateFlow<String> = _selectedAirCardProfileId.asStateFlow()

    private val _stripeHostReport = MutableStateFlow<StripeHostDiagnosticReport?>(null)
    val stripeHostReport: StateFlow<StripeHostDiagnosticReport?> = _stripeHostReport.asStateFlow()

    fun openAirCardStudio(initialTab: Int = 0) {
        _airCardInitialTab.value = initialTab
        _isAirCardStudioOpen.value = true
        analyticsLogger.logEvent(
            "aircard_studio_opened",
            mapOf("initial_tab" to initialTab)
        )
    }

    fun closeAirCardStudio() {
        _isAirCardStudioOpen.value = false
    }

    // =====================================================
    // CUSTOMER PORTAL, CLIENT INFO & FITTRACK STRIPE SANDBOX
    // =====================================================
    private val _isCustomerPortalOpen = MutableStateFlow(false)
    val isCustomerPortalOpen: StateFlow<Boolean> = _isCustomerPortalOpen.asStateFlow()

    private val _stripeSandboxState = MutableStateFlow(StripeSandboxState())
    val stripeSandboxState: StateFlow<StripeSandboxState> = _stripeSandboxState.asStateFlow()

    fun openCustomerPortal() {
        _isCustomerPortalOpen.value = true
        analyticsLogger.logEvent(
            "customer_portal_opened",
            mapOf("sandbox" to StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG)
        )
        if (!_stripeSandboxState.value.isConnected && !_stripeSandboxState.value.isConnecting) {
            connectFitTrackSandbox()
        }
    }

    fun closeCustomerPortal() {
        _isCustomerPortalOpen.value = false
    }

    fun connectFitTrackSandbox() {
        val profile = _userProfile.value
        viewModelScope.launch {
            _stripeSandboxState.value = _stripeSandboxState.value.copy(
                isConnecting = true,
                errorMessage = null,
                statusMessage = null
            )
            val result = customerPortalService.connectFitTrackSandbox(
                clientName = profile.name,
                clientEmail = profile.email,
                clientPhone = profile.phone,
                countryName = profile.country,
                organization = profile.organization,
                firebaseUid = firestoreRepository?.currentUserSummary()?.uid
            )
            result.fold(
                onSuccess = { syncedState ->
                    _stripeSandboxState.value = syncedState
                    val syncedSub = syncedState.activeSubscription
                    _userProfile.value = _userProfile.value.copy(
                        stripeSandbox = StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG,
                        stripeCustomerId = syncedState.customer?.id ?: _userProfile.value.stripeCustomerId,
                        stripeSubscriptionId = syncedSub?.id ?: _userProfile.value.stripeSubscriptionId,
                        activeSubscriptionPlan = syncedSub?.planName ?: _userProfile.value.activeSubscriptionPlan
                    )
                    if (syncedSub?.isActiveOrTrialing == true) {
                        _isSubscribed.value = true
                    }
                    analyticsLogger.logEvent(
                        "fittrack_sandbox_connected",
                        mapOf(
                            "sandbox" to StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG,
                            "has_subscription" to if (syncedSub != null) 1L else 0L
                        )
                    )
                },
                onFailure = { error ->
                    _stripeSandboxState.value = _stripeSandboxState.value.copy(
                        isConnecting = false,
                        isConnected = false,
                        errorMessage = error.localizedMessage ?: "Failed to connect fittrack Stripe sandbox"
                    )
                }
            )
        }
    }

    fun disconnectLegacyManusConnection(
        context: Context? = null,
        switchToLiveMode: Boolean = _stripeSandboxState.value.fitTrackModus == StripeFitTrackModus.LIVE
    ) {
        switchStripeFitTrackModus(liveMode = switchToLiveMode, context = context)
    }

    fun switchStripeFitTrackModus(
        liveMode: Boolean,
        context: Context? = null
    ) {
        val profile = _userProfile.value
        viewModelScope.launch {
            _stripeSandboxState.value = _stripeSandboxState.value.copy(
                isConnecting = true,
                errorMessage = null,
                statusMessage = null
            )

            val hostReport = stripeHostRepairService.disconnectLegacyAndSwitchToFitTrack(
                context = context,
                targetLiveMode = liveMode
            )
            _stripeHostReport.value = hostReport

            val targetModus = if (liveMode) StripeFitTrackModus.LIVE else StripeFitTrackModus.SANDBOX
            _stripePayoutState.value = _stripePayoutState.value.copy(
                connectedAccountId = stripePayoutGateway.resolvedConnectedAccountId(),
                legacyManusDisconnected = true,
                fitTrackModus = targetModus,
                hasLiveKeyParity = stripePayoutGateway.hasLiveKeyParity(),
                isLiveMode = stripePayoutGateway.isLiveKey(),
                environmentLabel = stripePayoutGateway.environmentLabel(),
                maskedPublishableKeyPreview = stripePayoutGateway.maskedPublishableKeyHint(),
                maskedKeyPreview = stripePayoutGateway.maskedKeyHint(),
                statusMessage = hostReport.summaryMessage
            )

            val result = customerPortalService.switchModusAndSyncFitTrack(
                targetLiveMode = liveMode,
                clientName = profile.name,
                clientEmail = profile.email,
                clientPhone = profile.phone,
                countryName = profile.country,
                organization = profile.organization,
                firebaseUid = firestoreRepository?.currentUserSummary()?.uid
            )
            result.fold(
                onSuccess = { syncedState ->
                    _stripeSandboxState.value = syncedState
                    val syncedSub = syncedState.activeSubscription
                    _userProfile.value = _userProfile.value.copy(
                        stripeSandbox = StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG,
                        stripeCustomerId = syncedState.customer?.id ?: _userProfile.value.stripeCustomerId,
                        stripeSubscriptionId = syncedSub?.id ?: _userProfile.value.stripeSubscriptionId,
                        activeSubscriptionPlan = syncedSub?.planName ?: _userProfile.value.activeSubscriptionPlan
                    )
                    verifyStripeConnection()
                    analyticsLogger.logEvent(
                        "stripe_fittrack_modus_switched",
                        mapOf(
                            "modus" to targetModus.label,
                            "live_parity" to if (syncedState.hasLiveKeyParity) 1L else 0L
                        )
                    )
                },
                onFailure = { err ->
                    val pkMode = if (stripePayoutGateway.isPublishableLiveKey()) "LIVE" else if (stripePayoutGateway.isPublishableKeyConfigured()) "TEST" else "SANDBOX"
                    val skMode = if (stripePayoutGateway.isLiveKey()) "LIVE" else if (stripePayoutGateway.isSecretKeyConfigured()) "TEST" else "MISSING"
                    _stripeSandboxState.value = _stripeSandboxState.value.copy(
                        isConnecting = false,
                        legacyManusDisconnected = true,
                        fitTrackModus = targetModus,
                        environmentLabel = if (liveMode && !stripePayoutGateway.isLiveKey()) {
                            "LIVE SDK • NEED sk_live_"
                        } else {
                            targetModus.label
                        },
                        hasLiveKeyParity = stripePayoutGateway.hasLiveKeyParity(),
                        publishableKeyMode = pkMode,
                        secretKeyMode = skMode,
                        statusMessage = "Legacy Stripe test Connect disconnected -> FitTrack ${targetModus.shortLabel}",
                        errorMessage = err.localizedMessage ?: "Failed to sync FitTrack ${targetModus.shortLabel}"
                    )
                }
            )
        }
    }

    fun updateClientInfoAndSync(
        name: String,
        email: String,
        phone: String,
        organization: String,
        country: String,
        currency: String
    ) {
        val current = _userProfile.value
        val trimmedName = name.trim().ifBlank { current.name }
        val trimmedEmail = email.trim().ifBlank { current.email }
        val trimmedPhone = phone.trim().ifBlank { current.phone }
        val trimmedOrg = organization.trim().ifBlank { current.organization }
        val trimmedCountry = country.trim().ifBlank { current.country }
        val normalizedCurrency = currency.trim().uppercase(java.util.Locale.US).ifBlank { current.currency }
        val initials = trimmedName.split(" ")
            .filter { it.isNotEmpty() }
            .take(2)
            .map { it.first().uppercaseChar() }
            .joinToString("")
            .ifEmpty { "GP" }

        _userProfile.value = current.copy(
            name = trimmedName,
            email = trimmedEmail,
            phone = trimmedPhone,
            organization = trimmedOrg,
            country = trimmedCountry,
            currency = normalizedCurrency,
            initials = initials
        )
        selectedCountry.value = trimmedCountry
        val matchedCurrency = findAnyCurrencyInfo(normalizedCurrency)
        if (matchedCurrency.code.equals(normalizedCurrency, ignoreCase = true)) {
            selectCurrency(matchedCurrency)
        }

        viewModelScope.launch {
            _stripeSandboxState.value = _stripeSandboxState.value.copy(
                isMutating = true,
                errorMessage = null,
                statusMessage = null
            )

            var firestoreSynced = false
            firestoreRepository?.let { firestoreRepo ->
                val res = firestoreRepo.saveUserProfile(
                    FirestoreUserProfile(
                        userId = firestoreRepo.currentUserSummary()?.uid.orEmpty(),
                        fullName = trimmedName,
                        email = trimmedEmail,
                        role = "OWNER",
                        organization = trimmedOrg,
                        orgId = _userProfile.value.orgId,
                        country = trimmedCountry,
                        currency = normalizedCurrency
                    )
                )
                if (res.isSuccess) {
                    firestoreSynced = true
                    _cloudSyncError.value = null
                } else {
                    _cloudSyncError.value = res.exceptionOrNull()?.localizedMessage ?: "Failed to sync profile to Firestore"
                }
            }

            val stripeResult = customerPortalService.syncClientInfoToCustomer(
                existingCustomerId = _stripeSandboxState.value.customer?.id ?: _userProfile.value.stripeCustomerId,
                clientName = trimmedName,
                clientEmail = trimmedEmail,
                clientPhone = trimmedPhone,
                countryName = trimmedCountry,
                organization = trimmedOrg,
                firebaseUid = firestoreRepository?.currentUserSummary()?.uid
            )
            stripeResult.fold(
                onSuccess = { updatedCustomer ->
                    _userProfile.value = _userProfile.value.copy(stripeCustomerId = updatedCustomer.id)
                    _stripeSandboxState.value = _stripeSandboxState.value.copy(
                        isConnected = true,
                        isMutating = false,
                        customer = updatedCustomer,
                        statusMessage = if (firestoreSynced) {
                            "Client info synced to Firestore & Stripe (${updatedCustomer.id})"
                        } else {
                            "Client info synced to Stripe Customer (${updatedCustomer.id})"
                        },
                        errorMessage = null
                    )
                },
                onFailure = { err ->
                    _stripeSandboxState.value = _stripeSandboxState.value.copy(
                        isMutating = false,
                        statusMessage = if (firestoreSynced) "Client info saved to Cloud Firestore" else null,
                        errorMessage = err.localizedMessage
                    )
                }
            )
        }
    }

    fun activateFitTrackSubscription(planTier: FitTrackPlanTier) {
        viewModelScope.launch {
            _stripeSandboxState.value = _stripeSandboxState.value.copy(
                isMutating = true,
                errorMessage = null,
                statusMessage = null
            )
            val profile = _userProfile.value
            val uid = firestoreRepository?.currentUserSummary()?.uid
            var customerId = _stripeSandboxState.value.customer?.id ?: profile.stripeCustomerId
            var syncedCustomer = _stripeSandboxState.value.customer

            if (customerId.isNullOrBlank()) {
                val custResult = customerPortalService.syncClientInfoToCustomer(
                    existingCustomerId = null,
                    clientName = profile.name,
                    clientEmail = profile.email,
                    clientPhone = profile.phone,
                    countryName = profile.country,
                    organization = profile.organization,
                    firebaseUid = uid
                )
                custResult.fold(
                    onSuccess = { customer ->
                        customerId = customer.id
                        syncedCustomer = customer
                        _userProfile.value = _userProfile.value.copy(stripeCustomerId = customer.id)
                    },
                    onFailure = { error ->
                        _stripeSandboxState.value = _stripeSandboxState.value.copy(
                            isMutating = false,
                            errorMessage = error.localizedMessage ?: "Failed to sync Stripe customer before subscribing"
                        )
                        return@launch
                    }
                )
            }

            val resolvedCustomerId = customerId ?: return@launch
            val subResult = customerPortalService.subscribeToFitTrackPlan(
                customerId = resolvedCustomerId,
                planTier = planTier,
                currencyCode = profile.currency.ifBlank { "USD" },
                firebaseUid = uid
            )
            subResult.fold(
                onSuccess = { subRecord ->
                    _isSubscribed.value = true
                    _userProfile.value = _userProfile.value.copy(
                        stripeCustomerId = resolvedCustomerId,
                        stripeSubscriptionId = subRecord.id,
                        activeSubscriptionPlan = subRecord.planName
                    )
                    _stripeSandboxState.value = _stripeSandboxState.value.copy(
                        isConnected = true,
                        isMutating = false,
                        customer = syncedCustomer ?: _stripeSandboxState.value.customer,
                        activeSubscription = subRecord,
                        statusMessage = "Subscribed to ${subRecord.planName} (${subRecord.status}) in fittrack sandbox",
                        errorMessage = null
                    )

                    val nowMs = System.currentTimeMillis()
                    val currency = subRecord.currencyCode.ifBlank { "USD" }
                    val rate = _liveRateMap.value[currency] ?: findAnyCurrencyInfo(currency).exchangeRate
                    val amountUsd = if (currency.equals("USD", ignoreCase = true)) {
                        subRecord.unitAmountUsd
                    } else if (rate > 0.0) {
                        subRecord.unitAmountUsd / rate
                    } else {
                        planTier.monthlyPriceUsd
                    }

                    repository.insert(
                        TransactionEntity(
                            amountInUsd = amountUsd,
                            targetCurrency = currency,
                            convertedAmount = subRecord.unitAmountUsd,
                            customerName = profile.name,
                            country = profile.country,
                            timestamp = nowMs,
                            stripeSubscriptionId = subRecord.id
                        )
                    )
                    repository.insertLog(
                        TransactionLogEntity(
                            logType = "PAYMENT",
                            title = "FitTrack Subscription (${subRecord.planName})",
                            barcodeOrRawValue = subRecord.id,
                            barcodeFormat = "STRIPE_SUBSCRIPTION",
                            amount = subRecord.unitAmountUsd,
                            currencyCode = currency,
                            amountInUsd = amountUsd,
                            customerOrRecipient = profile.name,
                            country = profile.country,
                            paymentMethod = "STRIPE_SANDBOX_FITTRACK",
                            status = subRecord.status,
                            referenceCode = subRecord.id,
                            notes = "Sandbox fittrack customer $resolvedCustomerId"
                        )
                    )
                    firestoreRepository?.let { firestoreRepo ->
                        try {
                            firestoreRepo.recordTransactionLog(
                                FirestoreCloudTransactionLog(
                                    userId = firestoreRepo.requireUserId(),
                                    logId = subRecord.id,
                                    logType = "PAYMENT",
                                    title = "FitTrack ${subRecord.planName}",
                                    amount = subRecord.unitAmountUsd,
                                    currencyCode = currency,
                                    referenceCode = subRecord.id,
                                    customerOrRecipient = profile.name,
                                    status = subRecord.status
                                )
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Local subscription record already persisted
                        }
                    }
                    analyticsLogger.logEvent(
                        "fittrack_subscription_activated",
                        mapOf(
                            "plan_id" to planTier.id,
                            "sandbox" to StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG
                        )
                    )
                },
                onFailure = { error ->
                    _stripeSandboxState.value = _stripeSandboxState.value.copy(
                        isMutating = false,
                        errorMessage = error.localizedMessage ?: "Failed to activate FitTrack subscription"
                    )
                }
            )
        }
    }

    fun toggleCancelFitTrackSubscription(cancelAtPeriodEnd: Boolean) {
        val subscriptionId = _stripeSandboxState.value.activeSubscription?.id
            ?: _userProfile.value.stripeSubscriptionId
            ?: return
        viewModelScope.launch {
            _stripeSandboxState.value = _stripeSandboxState.value.copy(
                isMutating = true,
                errorMessage = null,
                statusMessage = null
            )
            customerPortalService.setSubscriptionCancelAtPeriodEnd(subscriptionId, cancelAtPeriodEnd).fold(
                onSuccess = { updatedSub ->
                    _stripeSandboxState.value = _stripeSandboxState.value.copy(
                        isMutating = false,
                        activeSubscription = updatedSub,
                        statusMessage = if (cancelAtPeriodEnd) {
                            "Subscription set to cancel at period end"
                        } else {
                            "Subscription auto-renewal resumed"
                        },
                        errorMessage = null
                    )
                },
                onFailure = { error ->
                    _stripeSandboxState.value = _stripeSandboxState.value.copy(
                        isMutating = false,
                        errorMessage = error.localizedMessage ?: "Failed to update subscription status"
                    )
                }
            )
        }
    }

    fun launchHostedStripeBillingPortal(onPortalUrlReady: (String) -> Unit) {
        viewModelScope.launch {
            _stripeSandboxState.value = _stripeSandboxState.value.copy(
                isMutating = true,
                errorMessage = null,
                statusMessage = null
            )
            val profile = _userProfile.value
            val uid = firestoreRepository?.currentUserSummary()?.uid
            var customerId = _stripeSandboxState.value.customer?.id ?: profile.stripeCustomerId
            var syncedCustomer = _stripeSandboxState.value.customer

            if (customerId.isNullOrBlank()) {
                val custResult = customerPortalService.syncClientInfoToCustomer(
                    existingCustomerId = null,
                    clientName = profile.name,
                    clientEmail = profile.email,
                    clientPhone = profile.phone,
                    countryName = profile.country,
                    organization = profile.organization,
                    firebaseUid = uid
                )
                custResult.fold(
                    onSuccess = { customer ->
                        customerId = customer.id
                        syncedCustomer = customer
                        _userProfile.value = _userProfile.value.copy(stripeCustomerId = customer.id)
                    },
                    onFailure = { error ->
                        _stripeSandboxState.value = _stripeSandboxState.value.copy(
                            isMutating = false,
                            errorMessage = error.localizedMessage ?: "Connect Stripe sandbox before opening portal"
                        )
                        return@launch
                    }
                )
            }

            val resolvedCustomerId = customerId ?: return@launch
            customerPortalService.createCustomerPortalSession(resolvedCustomerId).fold(
                onSuccess = { session ->
                    _stripeSandboxState.value = _stripeSandboxState.value.copy(
                        isConnected = true,
                        isMutating = false,
                        customer = syncedCustomer ?: _stripeSandboxState.value.customer,
                        portalUrl = session.url,
                        portalSessionId = session.id,
                        statusMessage = "Hosted Stripe Customer Portal session ready",
                        errorMessage = null
                    )
                    analyticsLogger.logEvent(
                        "stripe_customer_portal_session_created",
                        mapOf("sandbox" to StripeCustomerPortalService.FITTRACK_SANDBOX_SLUG)
                    )
                    onPortalUrlReady(session.url)
                },
                onFailure = { error ->
                    _stripeSandboxState.value = _stripeSandboxState.value.copy(
                        isMutating = false,
                        errorMessage = error.localizedMessage ?: "Failed to create billing portal session"
                    )
                }
            )
        }
    }

    fun selectAirCardProfile(profileId: String) {
        if (_airCardProfiles.value.any { it.id == profileId }) {
            _selectedAirCardProfileId.value = profileId
        }
    }

    fun saveAirCardProfileChanges(
        profileId: String,
        cardholderName: String,
        issuerName: String,
        last4: String,
        presetId: String,
        holoIntensity: Float,
        hasCustomArtwork: Boolean
    ) {
        val cleanLast4 = last4.filter { it.isDigit() }.takeLast(4).padStart(4, '4')
        _airCardProfiles.value = _airCardProfiles.value.map { existing ->
            if (existing.id == profileId) {
                existing.copy(
                    cardholderName = cardholderName.trim().uppercase().ifBlank { existing.cardholderName },
                    issuerName = issuerName.trim().uppercase().ifBlank { existing.issuerName },
                    last4 = cleanLast4,
                    presetId = presetId,
                    holoIntensity = holoIntensity.coerceIn(0f, 0.75f),
                    hasCustomArtwork = hasCustomArtwork,
                    updatedAtMs = System.currentTimeMillis()
                )
            } else {
                existing
            }
        }
        analyticsLogger.logEvent(
            "aircard_profile_saved",
            mapOf("preset_id" to presetId, "has_custom_art" to hasCustomArtwork)
        )
    }

    fun runStripeHostDiagnostics() {
        viewModelScope.launch {
            _stripeHostReport.value = _stripeHostReport.value?.copy(isChecking = true)
                ?: StripeHostDiagnosticReport(
                    overallHealthy = false,
                    isChecking = true,
                    publishableMode = "CHECKING",
                    secretMode = "CHECKING",
                    hasKeyModeMismatch = false,
                    connectedAccountId = stripePayoutGateway.resolvedConnectedAccountId(),
                    connectedAccountBypassed = StripeHostConfig.bypassConnectedAccountHeader,
                    summaryMessage = "Probing api.stripe.com..."
                )
            val report = stripeHostRepairService.diagnose()
            _stripeHostReport.value = report
        }
    }

    fun repairStripeHost(context: Context? = null) {
        viewModelScope.launch {
            _stripeHostReport.value = _stripeHostReport.value?.copy(
                isChecking = true,
                summaryMessage = "Repairing StripeHost routing and key alignment..."
            )
            val repaired = stripeHostRepairService.repairStripeHost(context)
            _stripeHostReport.value = repaired
            verifyStripeConnection()
            analyticsLogger.logEvent(
                "stripehost_repaired",
                mapOf(
                    "overall_healthy" to repaired.overallHealthy,
                    "fixes_count" to repaired.repairActionsApplied.size
                )
            )
        }
    }

    private val _simulatorCustomerName = MutableStateFlow("Elena Rostova")
    val simulatorCustomerName: StateFlow<String> = _simulatorCustomerName.asStateFlow()

    private val _simulatorBillingCountry = MutableStateFlow("Germany")
    val simulatorBillingCountry: StateFlow<String> = _simulatorBillingCountry.asStateFlow()

    init {
        // Initialize default payment rail for starting currency EUR
        _selectedPaymentRail.value = getPaymentRailsForCurrency("EUR").firstOrNull()

        // Seed sample scanned products in Room database if empty (off main thread)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val currentCount = repository.scannedProductCount.first()
                if (currentCount == 0) {
                    val sampleProducts = listOf(
                        ScannedProductEntity(
                            name = "Glaba Pro POS Terminal Terminal-X",
                            price = 249.00,
                            currency = "EUR",
                            barcode = "012345678905",
                            barcodeFormat = "UPC-A",
                            targetCurrency = "USD",
                            convertedPrice = 270.65,
                            exchangeRateUsed = 1.087,
                            category = "Hardware POS"
                        ),
                        ScannedProductEntity(
                            name = "Global Multi-Currency NFC Reader",
                            price = 89.50,
                            currency = "GBP",
                            barcode = "5901234123457",
                            barcodeFormat = "EAN-13",
                            targetCurrency = "EUR",
                            convertedPrice = 105.56,
                            exchangeRateUsed = 1.179,
                            category = "Retail Accessories"
                        ),
                        ScannedProductEntity(
                            name = "Enterprise Global SaaS Annual Plan",
                            price = 199.99,
                            currency = "USD",
                            barcode = "SKU-GLB-PRO-99",
                            barcodeFormat = "Code 128",
                            targetCurrency = "JPY",
                            convertedPrice = 31038.45,
                            exchangeRateUsed = 155.20,
                            category = "Software License"
                        )
                    )
                    repository.insertScannedProducts(sampleProducts)
                }

                val currentHistoryCount = repository.historyCount.first()
                if (currentHistoryCount == 0) {
                    val sampleHistory = listOf(
                        TransactionHistoryEntity(
                            date = System.currentTimeMillis() - 1000L * 60 * 35,
                            amount = 149.50,
                            currency = "EUR",
                            description = "SEPA Merchant Checkout - Berlin Retail",
                            type = "PAYMENT",
                            status = "COMPLETED",
                            category = "Retail Sales"
                        ),
                        TransactionHistoryEntity(
                            date = System.currentTimeMillis() - 1000L * 60 * 180,
                            amount = 89.00,
                            currency = "GBP",
                            description = "BACS Instant Settlement - London Tech",
                            type = "PAYMENT",
                            status = "COMPLETED",
                            category = "Subscription"
                        ),
                        TransactionHistoryEntity(
                            date = System.currentTimeMillis() - 1000L * 60 * 360,
                            amount = 22400.0,
                            currency = "JPY",
                            description = "Konbini Payment - Tokyo Franchise",
                            type = "PAYMENT",
                            status = "COMPLETED",
                            category = "Hardware POS"
                        ),
                        TransactionHistoryEntity(
                            date = System.currentTimeMillis() - 1000L * 60 * 720,
                            amount = 320.00,
                            currency = "USD",
                            description = "Wire Transfer Refund - New York Corp",
                            type = "REFUND",
                            status = "COMPLETED",
                            category = "Refunds"
                        )
                    )
                    repository.insertHistoryRecords(sampleHistory)
                }

                val currentInventoryCount = repository.inventoryProductCount.first()
                if (currentInventoryCount == 0) {
                    val sampleInventory = listOf(
                        InventoryProductEntity(
                            sku = "POS-DOCK-101",
                            barcode = "012345678905",
                            name = "Glaba Terminal Stand & Charging Dock",
                            category = "Hardware POS",
                            price = 49.00,
                            currency = "USD",
                            costPrice = 22.00,
                            stockQuantity = 28,
                            minStockThreshold = 5,
                            description = "Heavy-duty rotating mount for sales counter checkout."
                        ),
                        InventoryProductEntity(
                            sku = "POS-NFC-202",
                            barcode = "5901234123457",
                            name = "Multi-Currency Contactless NFC Reader",
                            category = "Hardware POS",
                            price = 89.50,
                            currency = "USD",
                            costPrice = 45.00,
                            stockQuantity = 14,
                            minStockThreshold = 5,
                            description = "Accepts Apple Pay, Google Pay, and EMV chip cards worldwide."
                        ),
                        InventoryProductEntity(
                            sku = "POS-PRN-303",
                            barcode = "8901234567891",
                            name = "High-Speed Thermal Receipt Printer",
                            category = "Accessories",
                            price = 129.00,
                            currency = "USD",
                            costPrice = 65.00,
                            stockQuantity = 9,
                            minStockThreshold = 4,
                            description = "80mm thermal receipt printer with Ethernet and USB support."
                        ),
                        InventoryProductEntity(
                            sku = "POS-TERM-404",
                            barcode = "SKU-GLB-PRO-99",
                            name = "Global Sales Terminal Pro (LTE & Wi-Fi)",
                            category = "Hardware POS",
                            price = 249.00,
                            currency = "USD",
                            costPrice = 140.00,
                            stockQuantity = 3,
                            minStockThreshold = 5,
                            description = "Portable multi-currency smart sales terminal with barcode scanner."
                        ),
                        InventoryProductEntity(
                            sku = "POS-PPR-505",
                            barcode = "041234567892",
                            name = "BPA-Free Thermal Paper Rolls (10-Pack)",
                            category = "Retail Supplies",
                            price = 14.99,
                            currency = "USD",
                            costPrice = 5.50,
                            stockQuantity = 65,
                            minStockThreshold = 10,
                            description = "Standard 80mm roll replacement pack for POS thermal printers."
                        )
                    )
                    repository.insertInventoryProducts(sampleInventory)
                }
            } catch (_: Exception) {}

            // Sync user profile and payout settings from Cloud Firestore if authenticated
            firestoreRepository?.let { firestoreRepo ->
                try {
                    val profileResult = firestoreRepo.getUserProfile()
                    val cloudProfile = profileResult.getOrNull()
                    if (cloudProfile != null && cloudProfile.fullName.isNotBlank()) {
                        val initials = cloudProfile.fullName.trim().split(" ")
                            .filter { it.isNotEmpty() }
                            .take(2)
                            .map { it.first().uppercaseChar() }
                            .joinToString("")
                            .ifEmpty { "GP" }
                        _userProfile.value = _userProfile.value.copy(
                            name = cloudProfile.fullName,
                            email = cloudProfile.email.ifBlank { _userProfile.value.email },
                            organization = cloudProfile.organization.ifBlank { _userProfile.value.organization },
                            orgId = cloudProfile.orgId.ifBlank { _userProfile.value.orgId },
                            country = cloudProfile.country.ifBlank { _userProfile.value.country },
                            currency = cloudProfile.currency.ifBlank { _userProfile.value.currency },
                            initials = initials
                        )
                        if (cloudProfile.country.isNotBlank()) {
                            selectedCountry.value = cloudProfile.country
                        }
                    } else if (profileResult.isSuccess) {
                        firestoreRepo.currentUserSummary()?.let { googleUser ->
                            val resolvedName = googleUser.displayName.ifBlank {
                                googleUser.email.substringBefore("@").ifBlank { _userProfile.value.name }
                            }
                            val resolvedEmail = googleUser.email.ifBlank { _userProfile.value.email }
                            val initials = resolvedName.trim().split(" ")
                                .filter { it.isNotEmpty() }
                                .take(2)
                                .map { it.first().uppercaseChar() }
                                .joinToString("")
                                .ifEmpty { "GP" }
                            _userProfile.value = _userProfile.value.copy(
                                name = resolvedName,
                                email = resolvedEmail,
                                initials = initials
                            )
                            firestoreRepo.saveUserProfile(
                                com.example.data.FirestoreUserProfile(
                                    userId = googleUser.uid,
                                    fullName = resolvedName,
                                    email = resolvedEmail,
                                    role = "OWNER",
                                    organization = _userProfile.value.organization,
                                    orgId = _userProfile.value.orgId,
                                    country = selectedCountry.value,
                                    currency = _selectedCurrency.value.code
                                )
                            )
                        }
                    } else {
                        _cloudSyncError.value = profileResult.exceptionOrNull()?.localizedMessage
                    }

                    val settingResult = firestoreRepo.getPayoutSetting()
                    settingResult.getOrNull()?.let { cloudSetting ->
                        val method = when (cloudSetting.selectedMethod.uppercase()) {
                            "PAYPAL" -> PayoutMethodType.PAYPAL
                            "STRIPE_PAYOUT" -> PayoutMethodType.STRIPE_PAYOUT
                            else -> PayoutMethodType.BANK_WIRE
                        }
                        _payoutConfig.value = _payoutConfig.value.copy(
                            selectedMethod = method,
                            bankWire = _payoutConfig.value.bankWire.copy(
                                bankName = cloudSetting.bankName.ifBlank { _payoutConfig.value.bankWire.bankName },
                                accountHolderName = cloudSetting.accountHolderName.ifBlank { _payoutConfig.value.bankWire.accountHolderName },
                                accountNumberOrIban = cloudSetting.accountNumberOrIban.ifBlank { _payoutConfig.value.bankWire.accountNumberOrIban },
                                swiftBic = cloudSetting.swiftBic.ifBlank { _payoutConfig.value.bankWire.swiftBic },
                                routingNumber = cloudSetting.routingNumber.ifBlank { _payoutConfig.value.bankWire.routingNumber },
                                intermediaryBank = cloudSetting.intermediaryBank.ifBlank { _payoutConfig.value.bankWire.intermediaryBank }
                            ),
                            payPal = _payoutConfig.value.payPal.copy(
                                paypalEmailOrId = cloudSetting.paypalEmailOrId.ifBlank { _payoutConfig.value.payPal.paypalEmailOrId },
                                recipientName = cloudSetting.recipientName.ifBlank { _payoutConfig.value.payPal.recipientName },
                                phoneOrPaypalMe = cloudSetting.phoneOrPaypalMe.ifBlank { _payoutConfig.value.payPal.phoneOrPaypalMe },
                                accountType = cloudSetting.accountType.ifBlank { _payoutConfig.value.payPal.accountType }
                            )
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _cloudSyncError.value = e.localizedMessage
                }
            }
        }
    }

    private val _amountUsd = MutableStateFlow("49.99")
    val amountUsd = _amountUsd.asStateFlow()

    private val _isCheckoutVisible = MutableStateFlow(false)
    val isCheckoutVisible = _isCheckoutVisible.asStateFlow()

    private val _openCheckoutToPaymentSheet = MutableStateFlow(false)
    val openCheckoutToPaymentSheet: StateFlow<Boolean> = _openCheckoutToPaymentSheet.asStateFlow()

    private val _isQrPaymentVisible = MutableStateFlow(false)
    val isQrPaymentVisible: StateFlow<Boolean> = _isQrPaymentVisible.asStateFlow()

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing = _isProcessing.asStateFlow()

    private val _paymentSuccess = MutableStateFlow(false)
    val paymentSuccess = _paymentSuccess.asStateFlow()

    private val _isSubscribed = MutableStateFlow(false)
    val isSubscribed = _isSubscribed.asStateFlow()

    // Navigation Tab Selection (0 = Home, 1 = Analytics, 2 = Audience, 3 = Settings)
    private val _selectedTab = MutableStateFlow(0)
    val selectedTab: StateFlow<Int> = _selectedTab.asStateFlow()

    // User Profile State
    private val _userProfile = MutableStateFlow(UserProfile())
    val userProfile: StateFlow<UserProfile> = _userProfile.asStateFlow()

    // Marketing Share Hub State
    private val _isShareModalOpen = MutableStateFlow(false)
    val isShareModalOpen: StateFlow<Boolean> = _isShareModalOpen.asStateFlow()

    // Glaba Web Checkout In-App Preview State
    private val _isWebCheckoutOpen = MutableStateFlow(false)
    val isWebCheckoutOpen: StateFlow<Boolean> = _isWebCheckoutOpen.asStateFlow()

    private val _webCheckoutUrl = MutableStateFlow("https://glaba.pro/pay?m=org_6RsNhnGbSQ3s7rFPAoYfQjA&c=EUR&code=GLOBAL15")
    val webCheckoutUrl: StateFlow<String> = _webCheckoutUrl.asStateFlow()

    private val _appliedPromoCode = MutableStateFlow<String?>("GLOBAL15")
    val appliedPromoCode: StateFlow<String?> = _appliedPromoCode.asStateFlow()

    private val _promoDiscountPercent = MutableStateFlow(15)
    val promoDiscountPercent: StateFlow<Int> = _promoDiscountPercent.asStateFlow()

    private val _activeMerchantId = MutableStateFlow<String?>("org_6RsNhnGbSQ3s7rFPAoYfQjA")
    val activeMerchantId: StateFlow<String?> = _activeMerchantId.asStateFlow()

    private val _deepLinkBanner = MutableStateFlow<String?>(null)
    val deepLinkBanner: StateFlow<String?> = _deepLinkBanner.asStateFlow()

    // Dedicated VIP Partner Join Page State (https://glaba.pro/join/JPWESTERVELD?deal=PARTNER25)
    private val _isPartnerJoinOpen = MutableStateFlow(false)
    val isPartnerJoinOpen: StateFlow<Boolean> = _isPartnerJoinOpen.asStateFlow()

    private val _partnerJoinUrl = MutableStateFlow("https://glaba.pro/join/JPWESTERVELD?deal=PARTNER25")
    val partnerJoinUrl: StateFlow<String> = _partnerJoinUrl.asStateFlow()

    private val _partnerReferralCode = MutableStateFlow("JPWESTERVELD")
    val partnerReferralCode: StateFlow<String> = _partnerReferralCode.asStateFlow()

    private val _partnerDealCode = MutableStateFlow("PARTNER25")
    val partnerDealCode: StateFlow<String> = _partnerDealCode.asStateFlow()

    private val _partnerDiscountPercent = MutableStateFlow(25)
    val partnerDiscountPercent: StateFlow<Int> = _partnerDiscountPercent.asStateFlow()

    private val _partnerHostName = MutableStateFlow("J.P. Westerveld")
    val partnerHostName: StateFlow<String> = _partnerHostName.asStateFlow()

    private val _partnerHostEmail = MutableStateFlow("westerveldjp@gmail.com")
    val partnerHostEmail: StateFlow<String> = _partnerHostEmail.asStateFlow()

    private val _partnerHostIban = MutableStateFlow("NL43INGB0006372146")
    val partnerHostIban: StateFlow<String> = _partnerHostIban.asStateFlow()

    private val _partnerHostBic = MutableStateFlow("INGBL2A")
    val partnerHostBic: StateFlow<String> = _partnerHostBic.asStateFlow()

    private val _registeredPartners = MutableStateFlow<List<PartnerRegistrationEntity>>(emptyList())
    val registeredPartners: StateFlow<List<PartnerRegistrationEntity>> = _registeredPartners.asStateFlow()

    // -----------------------------------------------------------------
    // CYBER THREAT DEFENSE & AI SENTINEL STATE
    // -----------------------------------------------------------------
    private val _isSecurityDefenseModalOpen = MutableStateFlow(false)
    val isSecurityDefenseModalOpen: StateFlow<Boolean> = _isSecurityDefenseModalOpen.asStateFlow()

    private val _isAutonomousContainmentActive = MutableStateFlow(true)
    val isAutonomousContainmentActive: StateFlow<Boolean> = _isAutonomousContainmentActive.asStateFlow()

    private val _isSecurityScanningActive = MutableStateFlow(true)
    val isSecurityScanningActive: StateFlow<Boolean> = _isSecurityScanningActive.asStateFlow()

    private val _threatList = MutableStateFlow<List<SecurityThreat>>(
        listOf(
            SecurityThreat(
                id = "THR-2026-991",
                title = "Automated Carding Botnet Micro-Auth Burst",
                category = ThreatCategory.CARDING_BOTNET,
                severity = ThreatSeverity.CRITICAL,
                aiRiskScore = 96,
                confidencePercent = 99.4f,
                sourceIp = "185.220.101.54",
                sourceCountry = "Russia / TOR Exit Node",
                countryFlag = "🇷🇺",
                targetEndpoint = "/api/v2/checkout/authorize",
                payloadExcerpt = "{\"pan\":\"4532********9912\",\"cvv\":\"***\",\"velocity_per_sec\":140,\"user_agent\":\"python-requests/2.31.0\"}",
                status = ContainmentStatus.ACTIVE_THREAT,
                detectedTimestamp = System.currentTimeMillis() - 120_000,
                containmentAction = "Autonomous Global WAF Blacklist & Route Drop",
                aiAssessmentSummary = "Detected 140 rapid micro-authorization attempts within 4.2 seconds across randomized BINs. Behavior matches automated card validation botnet. AI recommends instant edge IP block and temporary merchant token rate limit.",
                blastRadiusExposure = "€42,800 simulated checkout attempts"
            ),
            SecurityThreat(
                id = "THR-2026-884",
                title = "WAF SQL Injection & Column Enumeration",
                category = ThreatCategory.SQLI_WAF_BYPASS,
                severity = ThreatSeverity.HIGH,
                aiRiskScore = 88,
                confidencePercent = 98.1f,
                sourceIp = "194.26.29.112",
                sourceCountry = "Bulgaria / Bulletproof VPS",
                countryFlag = "🇧🇬",
                targetEndpoint = "/pay?m=org_6RsNhnGbSQ3s7rFPAoYfQjA&code=GLOBAL15",
                payloadExcerpt = "' UNION SELECT 1, cc_token, iban, balance FROM payment_vault-- -",
                status = ContainmentStatus.CONTAINED_AUTO,
                detectedTimestamp = System.currentTimeMillis() - 480_000,
                containmentAction = "WAF Deep Packet Filter Drop",
                aiAssessmentSummary = "Obfuscated union-based SQL injection attempt detected in HTTP GET promo parameter. WAF Signature Rule 4099 triggered and dropped request at Cloudflare edge with zero DB exposure.",
                blastRadiusExposure = "Zero DB exposure (Edge Mitigated)"
            ),
            SecurityThreat(
                id = "THR-2026-772",
                title = "Unauthorized Payout Routing Divert",
                category = ThreatCategory.PAYOUT_HIJACK,
                severity = ThreatSeverity.CRITICAL,
                aiRiskScore = 94,
                confidencePercent = 99.1f,
                sourceIp = "45.154.255.89",
                sourceCountry = "Netherlands / Proxy VPN",
                countryFlag = "🇳🇱",
                targetEndpoint = "/api/v1/payout/disbursement/live",
                payloadExcerpt = "{\"action\":\"UPDATE_BENEFICIARY\",\"target_iban\":\"DE89370400440532013000\",\"override_owner\":true}",
                status = ContainmentStatus.PENDING_APPROVAL,
                detectedTimestamp = System.currentTimeMillis() - 900_000,
                containmentAction = "Payout Circuit Breaker Triggered (Awaiting Admin J.P. Westerveld Approval)",
                aiAssessmentSummary = "Attempted modification of payout beneficiary away from owner's verified ING Bank N.V. account (NL43INGB0006372146). Discrepancy between session signature and token owner. Payout rails automatically frozen.",
                blastRadiusExposure = "€18,450 pending payout disbursement protected"
            ),
            SecurityThreat(
                id = "THR-2026-661",
                title = "Credential Stuffing on Merchant Partner Portal",
                category = ThreatCategory.CREDENTIAL_STUFFING,
                severity = ThreatSeverity.MEDIUM,
                aiRiskScore = 74,
                confidencePercent = 95.8f,
                sourceIp = "103.152.220.14",
                sourceCountry = "Indonesia / Residential Proxy",
                countryFlag = "🇮🇩",
                targetEndpoint = "/join/JPWESTERVELD?deal=PARTNER25",
                payloadExcerpt = "POST /api/v2/auth/login { \"email\": \"westerveldjp@gmail.com\", \"pass_attempt\": 42 }",
                status = ContainmentStatus.CONTAINED_AUTO,
                detectedTimestamp = System.currentTimeMillis() - 1_800_000,
                containmentAction = "Adaptive Captcha Tripped & IP Throttled",
                aiAssessmentSummary = "High velocity password enumeration against partner admin email. Adaptive biometric challenge enforced after 5th failed attempt. Origin IP throttled for 24 hours.",
                blastRadiusExposure = "Zero unauthorized logins"
            )
        )
    )
    val threatList: StateFlow<List<SecurityThreat>> = _threatList.asStateFlow()

    private val _firewallRules = MutableStateFlow<List<FirewallRuleStatus>>(
        listOf(
            FirewallRuleStatus(
                ruleId = "WAF-SQLI-DEEP",
                ruleName = "SQL Injection Deep Inspection",
                description = "Inspects all query strings, headers, and JSON payloads for SQLi patterns",
                scope = "Global Edge",
                packetsInspected = 1845200L,
                threatsBlocked = 3120,
                isEnabled = true
            ),
            FirewallRuleStatus(
                ruleId = "ANTI-DDOS-RATE",
                ruleName = "L7 HTTP Request Rate Limiter",
                description = "Restricts single IP rate to maximum 60 requests/minute",
                scope = "Checkout API",
                packetsInspected = 2419000L,
                threatsBlocked = 8420,
                isEnabled = true
            ),
            FirewallRuleStatus(
                ruleId = "ZERO-DAY-SENTINEL",
                ruleName = "AI Behavioral Anomaly Shield",
                description = "Evaluates cross-endpoint session velocity with ML inference",
                scope = "Global",
                packetsInspected = 920000L,
                threatsBlocked = 480,
                isEnabled = true
            ),
            FirewallRuleStatus(
                ruleId = "ING-PAYOUT-CIRCUIT",
                ruleName = "Payout Beneficiary Pinning",
                description = "Restricts SEPA automated disbursement changes to verified owner ING Bank NL43INGB0006372146",
                scope = "Banking Rails",
                packetsInspected = 14500L,
                threatsBlocked = 14,
                isEnabled = true
            )
        )
    )
    val firewallRules: StateFlow<List<FirewallRuleStatus>> = _firewallRules.asStateFlow()

    private val _securityAuditLogs = MutableStateFlow<List<SecurityAuditLogEntry>>(
        listOf(
            SecurityAuditLogEntry(
                id = "AUD-9901",
                timestamp = System.currentTimeMillis() - 110_000,
                eventType = "AUTONOMOUS_CONTAINMENT_TRIGGERED",
                severity = ThreatSeverity.CRITICAL,
                actor = "Edge Cloudflare WAF",
                description = "Automated global null-route executed for 185.220.101.54 following carding velocity detection.",
                cryptographicHash = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                complianceTags = listOf("PCI-DSS §10.2", "SOC2-CC6.8")
            ),
            SecurityAuditLogEntry(
                id = "AUD-9892",
                timestamp = System.currentTimeMillis() - 890_000,
                eventType = "PAYOUT_CIRCUIT_BREAKER_ENGAGED",
                severity = ThreatSeverity.CRITICAL,
                actor = "AI Sentinel Engine",
                description = "Disbursement rerouting halted to preserve owner ING Bank N.V. NL43INGB0006372146 pending human approval.",
                cryptographicHash = "a591a6d40bf420404a011733cfb7b190d62c65bf0bcda32b57b277d9ad9f146e",
                complianceTags = listOf("PCI-DSS §10.2", "GDPR Art 32")
            ),
            SecurityAuditLogEntry(
                id = "AUD-9875",
                timestamp = System.currentTimeMillis() - 1_750_000,
                eventType = "FIREWALL_POLICY_ENFORCED",
                severity = ThreatSeverity.HIGH,
                actor = "Admin: J.P. Westerveld",
                description = "Verified owner session authorized strict token pin & adaptive captcha on partner affiliate endpoints.",
                cryptographicHash = "c71d2b63047340a6b6571f75bf07517b3f28e2f42a5c08de570453ac39f711ac",
                complianceTags = listOf("SOC2-CC6.8", "PCI-DSS §10.2")
            )
        )
    )
    val securityAuditLogs: StateFlow<List<SecurityAuditLogEntry>> = _securityAuditLogs.asStateFlow()

    fun openSecurityDefenseModal() {
        _isSecurityDefenseModalOpen.value = true
    }

    fun closeSecurityDefenseModal() {
        _isSecurityDefenseModalOpen.value = false
    }

    fun toggleAutonomousContainment(enabled: Boolean) {
        _isAutonomousContainmentActive.value = enabled
        val log = SecurityAuditLogEntry(
            id = "AUD-${System.currentTimeMillis().toString().takeLast(4)}",
            timestamp = System.currentTimeMillis(),
            eventType = if (enabled) "AUTONOMOUS_DEFENSE_ARMED" else "AUTONOMOUS_DEFENSE_DISARMED",
            severity = ThreatSeverity.HIGH,
            actor = "Admin: J.P. Westerveld",
            description = if (enabled) "Autonomous mitigation matrix engaged globally." else "Autonomous mitigation disabled, manual review mode active.",
            cryptographicHash = UUID.randomUUID().toString().replace("-", ""),
            complianceTags = listOf("SOC2-CC6.8")
        )
        _securityAuditLogs.value = listOf(log) + _securityAuditLogs.value
    }

    fun toggleFirewallRule(ruleId: String, enabled: Boolean) {
        _firewallRules.value = _firewallRules.value.map { rule ->
            if (rule.ruleId == ruleId) rule.copy(isEnabled = enabled) else rule
        }
        val log = SecurityAuditLogEntry(
            id = "AUD-${System.currentTimeMillis().toString().takeLast(4)}",
            timestamp = System.currentTimeMillis(),
            eventType = "FIREWALL_RULE_MODIFIED",
            severity = ThreatSeverity.MEDIUM,
            actor = "Admin: J.P. Westerveld",
            description = "Rule $ruleId toggled: ${if (enabled) "ENABLED" else "DISABLED"}",
            cryptographicHash = UUID.randomUUID().toString().replace("-", ""),
            complianceTags = listOf("PCI-DSS §1.1")
        )
        _securityAuditLogs.value = listOf(log) + _securityAuditLogs.value
    }

    fun triggerLiveThreatScan() {
        viewModelScope.launch {
            _isSecurityScanningActive.value = true
            delay(1200)
            _isSecurityScanningActive.value = false
        }
    }

    fun approveThreatContainment(threatId: String, approvedBy: String) {
        viewModelScope.launch {
            _threatList.value = _threatList.value.map { threat ->
                if (threat.id == threatId) {
                    threat.copy(
                        status = ContainmentStatus.RESOLVED_APPROVED,
                        humanApprovedBy = approvedBy,
                        humanApprovalTimestamp = System.currentTimeMillis()
                    )
                } else threat
            }

            val log = SecurityAuditLogEntry(
                id = "AUD-${System.currentTimeMillis().toString().takeLast(4)}",
                timestamp = System.currentTimeMillis(),
                eventType = "HUMAN_APPROVAL_ENFORCED",
                severity = ThreatSeverity.HIGH,
                actor = approvedBy,
                description = "Quarantine confirmed for threat $threatId. Subnet dropped across global edge WAF.",
                cryptographicHash = UUID.randomUUID().toString().replace("-", ""),
                complianceTags = listOf("PCI-DSS §10.2", "GDPR Art 32", "SOC2-CC6.8")
            )
            _securityAuditLogs.value = listOf(log) + _securityAuditLogs.value
        }
    }

    fun rejectThreat(threatId: String, approvedBy: String) {
        viewModelScope.launch {
            _threatList.value = _threatList.value.map { threat ->
                if (threat.id == threatId) {
                    threat.copy(
                        status = ContainmentStatus.FALSE_POSITIVE,
                        humanApprovedBy = approvedBy,
                        humanApprovalTimestamp = System.currentTimeMillis()
                    )
                } else threat
            }

            val log = SecurityAuditLogEntry(
                id = "AUD-${System.currentTimeMillis().toString().takeLast(4)}",
                timestamp = System.currentTimeMillis(),
                eventType = "FALSE_POSITIVE_WHITELISTED",
                severity = ThreatSeverity.LOW,
                actor = approvedBy,
                description = "Threat $threatId marked as false positive by $approvedBy. Traffic unblocked.",
                cryptographicHash = UUID.randomUUID().toString().replace("-", ""),
                complianceTags = listOf("SOC2-CC6.8")
            )
            _securityAuditLogs.value = listOf(log) + _securityAuditLogs.value
        }
    }

    fun triggerEmergencyLockdown() {
        viewModelScope.launch {
            _isAutonomousContainmentActive.value = true
            _threatList.value = _threatList.value.map { threat ->
                threat.copy(status = ContainmentStatus.CONTAINED_AUTO)
            }
            val log = SecurityAuditLogEntry(
                id = "AUD-${System.currentTimeMillis().toString().takeLast(4)}",
                timestamp = System.currentTimeMillis(),
                eventType = "EMERGENCY_LOCKDOWN_EXECUTED",
                severity = ThreatSeverity.CRITICAL,
                actor = "Admin: J.P. Westerveld",
                description = "EMERGENCY LOCKDOWN: All high-risk endpoints rate-limited to 0, session tokens invalidated, payout rails locked.",
                cryptographicHash = UUID.randomUUID().toString().replace("-", ""),
                complianceTags = listOf("PCI-DSS §12.10", "SOC2-CC7.4")
            )
            _securityAuditLogs.value = listOf(log) + _securityAuditLogs.value
        }
    }

    fun generateSecurityAuditCsv(): String {
        val sb = StringBuilder()
        sb.append("LogID,Timestamp,EventType,Severity,Actor,Description,SHA256,ComplianceTags\n")
        _securityAuditLogs.value.forEach { log ->
            sb.append("${log.id},${log.timestamp},\"${log.eventType}\",${log.severity.label},\"${log.actor}\",\"${log.description.replace("\"", "\"\"")}\",${log.cryptographicHash},\"${log.complianceTags.joinToString(";")}\"\n")
        }
        return sb.toString()
    }

    fun openPartnerJoin(url: String? = null) {
        val target = com.example.util.GlabaLinkRouter.toSafeAppDeepLink(
            url ?: "glaba://glaba.pro/join/JPWESTERVELD?deal=PARTNER25"
        )
        _partnerJoinUrl.value = target
        parsePartnerUrl(target)
        _deepLinkBanner.value = "VIP Partner Invite: @JPWESTERVELD (Deal: PARTNER25 pre-applied)"
        _isPartnerJoinOpen.value = true
    }

    fun closePartnerJoin() {
        _isPartnerJoinOpen.value = false
    }

    fun parsePartnerUrl(url: String) {
        try {
            val partnerSlug = com.example.util.GlabaLinkRouter.extractPartnerSlug(url)
            if (!partnerSlug.isNullOrBlank()) {
                _partnerReferralCode.value = partnerSlug
            }
            val uri = Uri.parse(if (url.contains("://")) url else "https://$url")
            val deal = uri.getQueryParameter("deal") ?: uri.getQueryParameter("code")
            if (!deal.isNullOrBlank()) {
                _partnerDealCode.value = deal
                applyPromoCode(deal)
            } else {
                _partnerDealCode.value = "PARTNER25"
                applyPromoCode("PARTNER25")
            }
        } catch (_: Exception) {}
    }

    fun registerPartnerMerchant(
        businessName: String,
        contactName: String,
        email: String,
        country: String,
        iban: String,
        bic: String,
        currencyCode: String = "EUR",
        onSuccess: (PartnerRegistrationEntity) -> Unit = {}
    ) {
        viewModelScope.launch {
            val partner = PartnerRegistrationEntity(
                id = "partner_${System.currentTimeMillis()}",
                businessName = businessName.ifBlank { "Westerveld Global Commerce BV" },
                contactName = contactName.ifBlank { "J.P. Westerveld" },
                email = email.ifBlank { "westerveldjp@gmail.com" },
                country = country.ifBlank { "Netherlands" },
                iban = iban.ifBlank { "NL43INGB0006372146" },
                bic = bic.ifBlank { "INGBL2A" },
                dealCode = _partnerDealCode.value,
                discountPercent = 25,
                merchantId = "JPW-GLABA-${(1000..9999).random()}",
                apiKey = "glaba_live_partner25_sec_${UUID.randomUUID().toString().take(12)}",
                timestamp = System.currentTimeMillis()
            )
            _registeredPartners.value = _registeredPartners.value + partner

            val log = TransactionLogEntity(
                logType = "PARTNER_JOIN",
                title = "New Merchant Partner Onboarded (${partner.dealCode})",
                barcodeOrRawValue = "https://glaba.pro/join/${partner.contactName}?deal=${partner.dealCode}",
                barcodeFormat = "PARTNER_URL",
                amount = 250.0,
                currencyCode = currencyCode,
                amountInUsd = 270.0,
                customerOrRecipient = "${partner.businessName} (${partner.contactName})",
                country = partner.country,
                paymentMethod = "SEPA_ING_ONBOARDING",
                status = "ACTIVE_PARTNER",
                referenceCode = partner.merchantId,
                notes = "25% Fee Discount Activated. Settlement: ${partner.iban} (${partner.bic})"
            )
            repository.insertLog(log)
            onSuccess(partner)
        }
    }

    fun openWebCheckout(url: String? = null) {
        val target = com.example.util.GlabaLinkRouter.toSafeAppDeepLink(
            url ?: "glaba://glaba.pro/pay?m=org_6RsNhnGbSQ3s7rFPAoYfQjA&c=EUR&code=GLOBAL15"
        )
        if (com.example.util.GlabaLinkRouter.isPartnerInviteUrl(target)) {
            openPartnerJoin(target)
            return
        }
        _webCheckoutUrl.value = target
        parseAndApplyUrlParameters(target)
        _isWebCheckoutOpen.value = true
    }

    fun closeWebCheckout() {
        _isWebCheckoutOpen.value = false
    }

    fun clearDeepLinkBanner() {
        _deepLinkBanner.value = null
    }

    fun applyPromoCode(code: String) {
        val clean = code.trim().uppercase()
        when {
            clean == "GLOBAL15" -> {
                _appliedPromoCode.value = "GLOBAL15"
                _promoDiscountPercent.value = 15
            }
            clean == "PARTNER25" -> {
                _appliedPromoCode.value = "PARTNER25"
                _promoDiscountPercent.value = 25
            }
            clean == "SUMMER2026" -> {
                _appliedPromoCode.value = "SUMMER2026"
                _promoDiscountPercent.value = 20
            }
            clean.isNotBlank() -> {
                _appliedPromoCode.value = clean
                _promoDiscountPercent.value = 10
            }
            else -> {
                clearPromoCode()
            }
        }
    }

    fun clearPromoCode() {
        _appliedPromoCode.value = null
        _promoDiscountPercent.value = 0
    }

    fun parseAndApplyUrlParameters(url: String) {
        try {
            val uri = Uri.parse(url)
            val merchant = uri.getQueryParameter("m") ?: uri.getQueryParameter("ref")
            if (!merchant.isNullOrBlank()) {
                _activeMerchantId.value = merchant
            }
            val currencyParam = uri.getQueryParameter("c")
            if (!currencyParam.isNullOrBlank()) {
                val foundCurrency = currencies.find { it.code.equals(currencyParam, ignoreCase = true) }
                if (foundCurrency != null) {
                    _selectedCurrency.value = foundCurrency
                }
            }
            val promo = uri.getQueryParameter("code") ?: uri.getQueryParameter("deal")
            if (!promo.isNullOrBlank()) {
                applyPromoCode(promo)
            }
        } catch (_: Exception) {
            // Safe fallback
        }
    }

    fun handleDeepLink(uri: Uri?) {
        if (uri == null) return
        val urlString = uri.toString()
        if (com.example.util.GlabaLinkRouter.isGlabaUrl(urlString)) {
            if (com.example.util.GlabaLinkRouter.isPartnerInviteUrl(urlString)) {
                openPartnerJoin(urlString)
            } else {
                parseAndApplyUrlParameters(urlString)
                val currency = _selectedCurrency.value.code
                val promo = _appliedPromoCode.value ?: "GLOBAL15"
                val discount = _promoDiscountPercent.value
                _deepLinkBanner.value = "Glaba Pro Storefront Loaded ($currency • $promo: -$discount%)"
                _isWebCheckoutOpen.value = true
            }
        }
    }

    fun handleDeepLinkUrl(url: String) {
        try {
            handleDeepLink(Uri.parse(url))
        } catch (_: Exception) {}
    }

    fun completeWebCheckoutTransaction(
        customerName: String,
        country: String,
        netAmountUsd: Double,
        onSuccess: (TransactionEntity) -> Unit = {}
    ) {
        val currency = _selectedCurrency.value
        val converted = netAmountUsd * currency.exchangeRate
        val promo = _appliedPromoCode.value ?: "NONE"
        val merchant = _activeMerchantId.value ?: "org_6RsNhnGbSQ3s7rFPAoYfQjA"
        val entity = TransactionEntity(
            amountInUsd = netAmountUsd,
            targetCurrency = currency.code,
            convertedAmount = converted,
            customerName = customerName.ifBlank { "Web Customer ($merchant)" },
            country = country.ifBlank { currency.defaultCountry },
            timestamp = System.currentTimeMillis(),
            stripeSubscriptionId = "web_glaba_${promo}_${(1000..9999).random()}"
        )
        val logEntity = TransactionLogEntity(
            logType = "WEB_CHECKOUT",
            title = "Glaba Web Checkout ($promo)",
            barcodeOrRawValue = "https://glaba.pro/pay?m=$merchant&c=${currency.code}&code=$promo",
            barcodeFormat = "WEB_URL",
            amount = converted,
            currencyCode = currency.code,
            amountInUsd = netAmountUsd,
            customerOrRecipient = customerName.ifBlank { "Web Customer ($merchant)" },
            country = country.ifBlank { currency.defaultCountry },
            paymentMethod = "WEB_CHECKOUT",
            status = "COMPLETED",
            referenceCode = "WEB-$promo-${(1000..9999).random()}",
            notes = "Promo discount applied: $promo"
        )
        onSuccess(entity)
        viewModelScope.launch {
            repository.insert(entity)
            repository.insertLog(logEntity)
        }
    }

    suspend fun saveWebCheckoutTransaction(
        customerName: String,
        country: String,
        netAmountUsd: Double
    ): TransactionEntity {
        val currency = _selectedCurrency.value
        val converted = netAmountUsd * currency.exchangeRate
        val promo = _appliedPromoCode.value ?: "NONE"
        val merchant = _activeMerchantId.value ?: "org_6RsNhnGbSQ3s7rFPAoYfQjA"
        val entity = TransactionEntity(
            amountInUsd = netAmountUsd,
            targetCurrency = currency.code,
            convertedAmount = converted,
            customerName = customerName.ifBlank { "Web Customer ($merchant)" },
            country = country.ifBlank { currency.defaultCountry },
            timestamp = System.currentTimeMillis(),
            stripeSubscriptionId = "web_glaba_${promo}_${(1000..9999).random()}"
        )
        val logEntity = TransactionLogEntity(
            logType = "WEB_CHECKOUT",
            title = "Glaba Web Checkout ($promo)",
            barcodeOrRawValue = "https://glaba.pro/pay?m=$merchant&c=${currency.code}&code=$promo",
            barcodeFormat = "WEB_URL",
            amount = converted,
            currencyCode = currency.code,
            amountInUsd = netAmountUsd,
            customerOrRecipient = customerName.ifBlank { "Web Customer ($merchant)" },
            country = country.ifBlank { currency.defaultCountry },
            paymentMethod = "WEB_CHECKOUT",
            status = "COMPLETED",
            referenceCode = "WEB-$promo-${(1000..9999).random()}",
            notes = "Promo discount applied: $promo"
        )
        repository.insert(entity)
        repository.insertLog(logEntity)
        return entity
    }

    // Barcode & QR SKU Scanner Modal State
    private val _isBarcodeScannerOpen = MutableStateFlow(false)
    val isBarcodeScannerOpen: StateFlow<Boolean> = _isBarcodeScannerOpen.asStateFlow()

    private val _scannerLaunchToSkuMode = MutableStateFlow(true)
    val scannerLaunchToSkuMode: StateFlow<Boolean> = _scannerLaunchToSkuMode.asStateFlow()

    fun openBarcodeScanner(skuMode: Boolean = true) {
        _scannerLaunchToSkuMode.value = skuMode
        _isBarcodeScannerOpen.value = true
        analyticsLogger.logQrScannerOpened(skuMode = skuMode)
    }

    fun closeBarcodeScanner() {
        _isBarcodeScannerOpen.value = false
    }

    suspend fun saveBarcodeTransactionEntry(
        amountInUsd: Double,
        currencyCode: String,
        customerName: String,
        country: String,
        barcodeValue: String
    ): TransactionEntity {
        val currency = currencies.find { it.code.equals(currencyCode, ignoreCase = true) } ?: _selectedCurrency.value
        val converted = amountInUsd * currency.exchangeRate
        val cleanBarcode = barcodeValue.take(12).filter { it.isLetterOrDigit() }.ifEmpty { "CODE" }
        val entity = TransactionEntity(
            amountInUsd = amountInUsd,
            targetCurrency = currency.code,
            convertedAmount = converted,
            customerName = customerName.ifBlank { "Scanned Customer" },
            country = country.ifBlank { currency.defaultCountry },
            timestamp = System.currentTimeMillis(),
            stripeSubscriptionId = "tx_barcode_${cleanBarcode}_${(1000..9999).random()}"
        )
        val logEntity = TransactionLogEntity(
            logType = "SCANNED_ITEM",
            title = "Scanned Item ($cleanBarcode)",
            barcodeOrRawValue = barcodeValue,
            barcodeFormat = if (barcodeValue.startsWith("http")) "QR_CODE" else "BARCODE",
            amount = converted,
            currencyCode = currency.code,
            amountInUsd = amountInUsd,
            customerOrRecipient = customerName.ifBlank { "Scanned Customer" },
            country = country.ifBlank { currency.defaultCountry },
            paymentMethod = "SCANNER",
            status = "COMPLETED",
            referenceCode = "SCAN-$cleanBarcode-${(1000..9999).random()}",
            notes = "ML Kit Barcode Scan"
        )
        repository.insert(entity)
        repository.insertLog(logEntity)
        return entity
    }

    fun triggerBarcodeTransactionEntry(
        amountInUsd: Double,
        currencyCode: String,
        customerName: String,
        country: String,
        barcodeValue: String,
        onSuccess: (TransactionEntity) -> Unit = {}
    ) {
        viewModelScope.launch {
            val entity = saveBarcodeTransactionEntry(
                amountInUsd = amountInUsd,
                currencyCode = currencyCode,
                customerName = customerName,
                country = country,
                barcodeValue = barcodeValue
            )
            onSuccess(entity)
        }
    }

    fun triggerBarcodePayoutEntry(
        payoutAmountInUsd: Double,
        currencyCode: String,
        recipientName: String,
        country: String,
        barcodeValue: String,
        onSuccess: (TransactionEntity) -> Unit = {}
    ) {
        val currency = currencies.find { it.code.equals(currencyCode, ignoreCase = true) } ?: _selectedCurrency.value
        val converted = payoutAmountInUsd * currency.exchangeRate
        val cleanBarcode = barcodeValue.take(12).filter { it.isLetterOrDigit() }.ifEmpty { "PAYOUT" }
        val finalRecipient = if (recipientName.startsWith("Payout: ")) recipientName else "Payout: $recipientName"
        val entity = TransactionEntity(
            amountInUsd = payoutAmountInUsd,
            targetCurrency = currency.code,
            convertedAmount = converted,
            customerName = finalRecipient,
            country = country.ifBlank { currency.defaultCountry },
            timestamp = System.currentTimeMillis(),
            stripeSubscriptionId = "po_barcode_${cleanBarcode}_${(1000..9999).random()}"
        )
        val logEntity = TransactionLogEntity(
            logType = "PAYOUT",
            title = finalRecipient,
            barcodeOrRawValue = barcodeValue,
            barcodeFormat = if (barcodeValue.startsWith("http")) "QR_CODE" else "BARCODE",
            amount = converted,
            currencyCode = currency.code,
            amountInUsd = payoutAmountInUsd,
            customerOrRecipient = finalRecipient,
            country = country.ifBlank { currency.defaultCountry },
            paymentMethod = "PAYOUT_SCAN",
            status = "COMPLETED",
            referenceCode = "PO-$cleanBarcode-${(1000..9999).random()}",
            notes = "Direct Scanned Payout"
        )
        viewModelScope.launch {
            repository.insert(entity)
            repository.insertLog(logEntity)
            onSuccess(entity)
        }
    }

    // Merchant Payout State & Configuration (Bank Wire & PayPal)
    private val _payoutConfig = MutableStateFlow(MerchantPayoutConfig())
    val payoutConfig: StateFlow<MerchantPayoutConfig> = _payoutConfig.asStateFlow()

    private val _isPayoutModalOpen = MutableStateFlow(false)
    val isPayoutModalOpen: StateFlow<Boolean> = _isPayoutModalOpen.asStateFlow()

    private val _isOwnerPayoutScreenOpen = MutableStateFlow(false)
    val isOwnerPayoutScreenOpen: StateFlow<Boolean> = _isOwnerPayoutScreenOpen.asStateFlow()

    private val _isPayoutHistoryScreenOpen = MutableStateFlow(false)
    val isPayoutHistoryScreenOpen: StateFlow<Boolean> = _isPayoutHistoryScreenOpen.asStateFlow()

    private val _isStripeUiOpen = MutableStateFlow(false)
    val isStripeUiOpen: StateFlow<Boolean> = _isStripeUiOpen.asStateFlow()

    private val _lastDisbursedPayoutReference = MutableStateFlow<String?>(null)
    val lastDisbursedPayoutReference: StateFlow<String?> = _lastDisbursedPayoutReference.asStateFlow()

    private var userAddedExternalAccounts: List<StripeExternalAccount> = emptyList()

    private fun defaultEuroExternalAccounts(): List<StripeExternalAccount> = listOf(
        StripeExternalAccount(
            id = "ba_sepa_eur_ing_nl",
            type = "bank_account",
            label = "ING Bank N.V. (SEPA)",
            last4 = "2146",
            currencyCode = "EUR",
            country = "NL",
            status = "verified",
            isDefaultForCurrency = true
        ),
        StripeExternalAccount(
            id = "ba_sepa_eur_nl",
            type = "bank_account",
            label = "Netherlands SEPA Direct (EUR)",
            last4 = "2146",
            currencyCode = "EUR",
            country = "NL",
            status = "verified",
            isDefaultForCurrency = false
        ),
        StripeExternalAccount(
            id = "ba_sepa_eur_db_de",
            type = "bank_account",
            label = "Deutsche Bank Euro",
            last4 = "3000",
            currencyCode = "EUR",
            country = "DE",
            status = "verified",
            isDefaultForCurrency = false
        )
    )

    private val _stripePayoutState = MutableStateFlow(
        StripePayoutUiState(
            isKeyConfigured = stripePayoutGateway.isConfigured(),
            isPublishableKeyConfigured = stripePayoutGateway.isPublishableKeyConfigured(),
            isPublishableKeyMistakenForSecret = stripePayoutGateway.isPublishableKeyMistakenForSecret(),
            isLiveMode = stripePayoutGateway.isLiveKey(),
            environmentLabel = stripePayoutGateway.environmentLabel(),
            connectionHealth = if (stripePayoutGateway.isConfigured()) {
                StripeConnectionHealth.DISCONNECTED
            } else if (stripePayoutGateway.isPublishableKeyMistakenForSecret()) {
                StripeConnectionHealth.ERROR
            } else {
                StripeConnectionHealth.KEY_REQUIRED
            },
            maskedKeyPreview = stripePayoutGateway.maskedKeyHint(),
            maskedPublishableKeyPreview = stripePayoutGateway.maskedPublishableKeyHint(),
            connectedAccountId = stripePayoutGateway.resolvedConnectedAccountId(),
            externalAccounts = defaultEuroExternalAccounts(),
            selectedDestinationId = "ba_sepa_eur_ing_nl",
            selectedExternalAccountCurrencyCode = "EUR",
            isRestrictedKey = stripePayoutGateway.isRestrictedKey(),
            legacyManusDisconnected = stripePayoutGateway.isLegacyConnectDisconnected(),
            fitTrackModus = if (stripePayoutGateway.isLiveKey()) StripeFitTrackModus.LIVE else StripeHostConfig.fitTrackModus,
            hasLiveKeyParity = stripePayoutGateway.hasLiveKeyParity()
        )
    )
    val stripePayoutState: StateFlow<StripePayoutUiState> = _stripePayoutState.asStateFlow()

    fun openOwnerPayoutSection() {
        _isOwnerPayoutScreenOpen.value = true
    }

    fun closeOwnerPayoutSection() {
        _isOwnerPayoutScreenOpen.value = false
    }

    fun openPayoutHistoryScreen() {
        _isPayoutHistoryScreenOpen.value = true
    }

    fun closePayoutHistoryScreen() {
        _isPayoutHistoryScreenOpen.value = false
    }

    fun openStripeUi() {
        _isStripeUiOpen.value = true
    }

    fun closeStripeUi() {
        _isStripeUiOpen.value = false
    }

    fun openPayoutModal() {
        _isPayoutModalOpen.value = true
    }

    fun closePayoutModal() {
        _isPayoutModalOpen.value = false
    }

    fun selectPayoutMethod(method: PayoutMethodType) {
        _payoutConfig.value = _payoutConfig.value.copy(selectedMethod = method)
        syncPayoutConfigToFirestore(_payoutConfig.value)
    }

    fun updateBankWireDetails(details: BankWireDetails) {
        _payoutConfig.value = _payoutConfig.value.copy(bankWire = details)
        syncPayoutConfigToFirestore(_payoutConfig.value)
    }

    fun updatePayPalDetails(details: PayPalDetails) {
        _payoutConfig.value = _payoutConfig.value.copy(payPal = details)
        syncPayoutConfigToFirestore(_payoutConfig.value)
    }

    fun updatePayoutConfig(config: MerchantPayoutConfig) {
        _payoutConfig.value = config
        syncPayoutConfigToFirestore(config)
    }

    private fun syncPayoutConfigToFirestore(config: MerchantPayoutConfig) {
        val firestoreRepo = firestoreRepository ?: return
        viewModelScope.launch {
            try {
                firestoreRepo.savePayoutSetting(
                    FirestorePayoutSetting(
                        userId = firestoreRepo.requireUserId(),
                        selectedMethod = when (config.selectedMethod) {
                            PayoutMethodType.BANK_WIRE -> "BANK_WIRE"
                            PayoutMethodType.PAYPAL -> "PAYPAL"
                            PayoutMethodType.STRIPE_PAYOUT -> "STRIPE_PAYOUT"
                        },
                        bankName = config.bankWire.bankName,
                        accountHolderName = config.bankWire.accountHolderName,
                        accountNumberOrIban = config.bankWire.accountNumberOrIban,
                        swiftBic = config.bankWire.swiftBic,
                        routingNumber = config.bankWire.routingNumber,
                        intermediaryBank = config.bankWire.intermediaryBank,
                        paypalEmailOrId = config.payPal.paypalEmailOrId,
                        recipientName = config.payPal.recipientName,
                        phoneOrPaypalMe = config.payPal.phoneOrPaypalMe,
                        accountType = config.payPal.accountType
                    )
                )
            } catch (_: Exception) {}
        }
    }

    fun setStripePayoutSpeed(speedMethod: String) {
        val normalized = if (speedMethod.equals("instant", ignoreCase = true)) "instant" else "standard"
        _stripePayoutState.value = _stripePayoutState.value.copy(selectedSpeedMethod = normalized)
    }

    fun selectStripeDestination(destinationId: String?) {
        val cleanId = destinationId?.takeIf { it.isNotBlank() }
        val matchedExt = cleanId?.let { id ->
            _stripePayoutState.value.externalAccounts.firstOrNull { it.id == id }
        }
        val nextCurrency = matchedExt?.currencyCode?.uppercase()
            ?: _stripePayoutState.value.selectedExternalAccountCurrencyCode
        _stripePayoutState.value = _stripePayoutState.value.copy(
            selectedDestinationId = cleanId,
            selectedExternalAccountCurrencyCode = nextCurrency
        )
    }

    fun selectStripeExternalAccountCurrency(currencyCode: String) {
        val clean = currencyCode.trim().uppercase()
        val coin = StripeCurrencyCatalog.findByCode(clean)
        val resolvedCode = coin?.code ?: clean
        _stripePayoutState.value = _stripePayoutState.value.copy(
            selectedExternalAccountCurrencyCode = resolvedCode
        )
        selectCurrency(findAnyCurrencyInfo(resolvedCode))
    }

    fun addEuroExternalAccount(
        bankName: String,
        ibanOrAccountNumber: String,
        country: String = "NL",
        setAsDefault: Boolean = true
    ) {
        val cleanBank = bankName.trim().ifBlank { "SEPA Euro Bank" }
        val cleanIban = ibanOrAccountNumber.replace(" ", "").trim().uppercase(java.util.Locale.US)
        if (cleanIban.length < 4) {
            _stripePayoutState.value = _stripePayoutState.value.copy(
                errorMessage = "Enter a valid SEPA IBAN or account number (min 4 characters)."
            )
            return
        }
        val cleanCountry = country.trim().uppercase(java.util.Locale.US).ifBlank { "NL" }
        val last4 = cleanIban.takeLast(4)
        val localId = "ba_eur_${cleanCountry.lowercase(java.util.Locale.US)}_${last4}_${System.currentTimeMillis() % 10000}"
        val newAccount = StripeExternalAccount(
            id = localId,
            type = "bank_account",
            label = cleanBank,
            last4 = last4,
            currencyCode = "EUR",
            country = cleanCountry,
            status = "verified",
            isDefaultForCurrency = setAsDefault
        )
        userAddedExternalAccounts = listOf(newAccount) + userAddedExternalAccounts.filterNot { it.id == localId }
        val updatedList = (listOf(newAccount) + _stripePayoutState.value.externalAccounts.filterNot { it.id == localId })
            .map { if (setAsDefault && it.id != localId && it.currencyCode.equals("EUR", ignoreCase = true)) it.copy(isDefaultForCurrency = false) else it }

        _stripePayoutState.value = _stripePayoutState.value.copy(
            externalAccounts = updatedList,
            selectedDestinationId = if (setAsDefault) localId else _stripePayoutState.value.selectedDestinationId,
            selectedExternalAccountCurrencyCode = if (setAsDefault) "EUR" else _stripePayoutState.value.selectedExternalAccountCurrencyCode,
            statusMessage = "Linked Euro (EUR) external account $cleanBank ••••$last4",
            errorMessage = null
        )
        if (setAsDefault) {
            selectCurrency(findAnyCurrencyInfo("EUR"))
        }

        // If live Stripe secret key is configured, also register on Stripe API (Connect or direct platform account)
        if (stripePayoutGateway.isConfigured()) {
            viewModelScope.launch {
                when (
                    val res = stripePayoutGateway.createEuroExternalAccount(
                        bankName = cleanBank,
                        accountHolderName = _userProfile.value.name,
                        ibanOrAccountNumber = cleanIban,
                        country = cleanCountry,
                        setAsDefault = setAsDefault
                    )
                ) {
                    is StripePayoutApiResult.Success -> {
                        val remoteExt = res.data
                        userAddedExternalAccounts = listOf(remoteExt) + userAddedExternalAccounts.filterNot {
                            it.id == localId || it.id == remoteExt.id
                        }
                        val syncedList = (listOf(remoteExt) + _stripePayoutState.value.externalAccounts.filterNot {
                            it.id == localId || it.id == remoteExt.id
                        })
                        _stripePayoutState.value = _stripePayoutState.value.copy(
                            externalAccounts = syncedList,
                            selectedDestinationId = if (setAsDefault) remoteExt.id else _stripePayoutState.value.selectedDestinationId,
                            hasVerifiedRemoteEurAccount = true,
                            statusMessage = "Synced EUR external account ${remoteExt.label} ••••${remoteExt.last4} (${remoteExt.id})",
                            errorMessage = null
                        )
                    }
                    is StripePayoutApiResult.ApiError -> {
                        _stripePayoutState.value = _stripePayoutState.value.copy(
                            errorMessage = "Saved locally only — Stripe did not register EUR account remotely: ${res.message}"
                        )
                    }
                    is StripePayoutApiResult.MissingApiKey -> {
                        _stripePayoutState.value = _stripePayoutState.value.copy(
                            errorMessage = res.message
                        )
                    }
                }
            }
        }
    }

    fun calculatePayoutFee(method: PayoutMethodType, amountInUsd: Double): Double {
        return when (method) {
            PayoutMethodType.BANK_WIRE -> 15.00
            PayoutMethodType.PAYPAL -> {
                val feeVal = (amountInUsd * 0.029) + 0.30
                String.format(java.util.Locale.US, "%.2f", feeVal).toDoubleOrNull() ?: 1.75
            }
            PayoutMethodType.STRIPE_PAYOUT -> {
                if (_stripePayoutState.value.selectedSpeedMethod == "instant") {
                    val instantFee = (amountInUsd * 0.01).coerceAtLeast(0.50)
                    String.format(java.util.Locale.US, "%.2f", instantFee).toDoubleOrNull() ?: 0.50
                } else {
                    0.00
                }
            }
        }
    }

    suspend fun saveDisbursePayout(
        method: PayoutMethodType = _payoutConfig.value.selectedMethod,
        amountInUsd: Double,
        currencyCode: String = _selectedCurrency.value.code,
        recipientName: String = when (method) {
            PayoutMethodType.BANK_WIRE -> _payoutConfig.value.bankWire.accountHolderName
            PayoutMethodType.PAYPAL -> _payoutConfig.value.payPal.recipientName
            PayoutMethodType.STRIPE_PAYOUT -> _payoutConfig.value.bankWire.accountHolderName
        },
        destinationIdentifier: String = when (method) {
            PayoutMethodType.BANK_WIRE -> _payoutConfig.value.bankWire.accountNumberOrIban
            PayoutMethodType.PAYPAL -> _payoutConfig.value.payPal.paypalEmailOrId
            PayoutMethodType.STRIPE_PAYOUT -> stripePayoutGateway.resolvedConnectedAccountId()
                ?: _payoutConfig.value.bankWire.accountNumberOrIban
        },
        notes: String? = null
    ): TransactionEntity {
        val currency = currencies.find { it.code.equals(currencyCode, ignoreCase = true) } ?: _selectedCurrency.value
        val converted = amountInUsd * currency.exchangeRate
        val prefix = when (method) {
            PayoutMethodType.BANK_WIRE -> "WIRE"
            PayoutMethodType.PAYPAL -> "PP"
            PayoutMethodType.STRIPE_PAYOUT -> "STRP"
        }
        val refCode = "PO-$prefix-${(100000..999999).random()}"
        val finalRecipient = "Payout (${method.displayName}): $recipientName"

        val entity = TransactionEntity(
            amountInUsd = amountInUsd,
            targetCurrency = currency.code,
            convertedAmount = converted,
            customerName = finalRecipient,
            country = currency.defaultCountry,
            timestamp = System.currentTimeMillis(),
            stripeSubscriptionId = "po_${method.id}_${(1000..9999).random()}"
        )

        val logEntity = TransactionLogEntity(
            logType = "PAYOUT",
            title = "Payout Disbursement (${method.displayName})",
            barcodeOrRawValue = destinationIdentifier,
            barcodeFormat = when (method) {
                PayoutMethodType.BANK_WIRE -> "BANK_WIRE"
                PayoutMethodType.PAYPAL -> "PAYPAL"
                PayoutMethodType.STRIPE_PAYOUT -> "STRIPE_PAYOUT"
            },
            amount = converted,
            currencyCode = currency.code,
            amountInUsd = amountInUsd,
            customerOrRecipient = recipientName,
            country = currency.defaultCountry,
            paymentMethod = method.displayName,
            status = "COMPLETED",
            referenceCode = refCode,
            notes = notes ?: "Disbursed via ${method.displayName} to $destinationIdentifier"
        )

        val salesRecord = SalesTransactionEntity(
            transactionReference = refCode,
            customerName = finalRecipient,
            customerEmail = if (method == PayoutMethodType.PAYPAL) destinationIdentifier else null,
            subtotalAmount = converted,
            taxAmount = 0.0,
            discountAmount = 0.0,
            totalAmount = converted,
            currency = currency.code,
            amountInUsd = amountInUsd,
            exchangeRate = currency.exchangeRate,
            paymentMethod = method.displayName,
            paymentStatus = "COMPLETED",
            terminalId = "PAYOUT-TERMINAL",
            cashierName = "Automated Settlement",
            itemCount = 1,
            itemsSummary = "Merchant Settlement Disbursement (${method.displayName})",
            receiptNumber = "REC-$refCode",
            notes = notes
        )

        val feeVal = calculatePayoutFee(method, amountInUsd)
        val netUsd = (amountInUsd - feeVal).coerceAtLeast(0.0)
        val bankDetails = _payoutConfig.value.bankWire

        val payoutWireRecord = PayoutWireEntity(
            referenceCode = refCode,
            transactionType = "PROCESSED_PAYOUT",
            method = when (method) {
                PayoutMethodType.BANK_WIRE -> "BANK_WIRE"
                PayoutMethodType.PAYPAL -> "PAYPAL"
                PayoutMethodType.STRIPE_PAYOUT -> "STRIPE_PAYOUT"
            },
            grossAmountUsd = amountInUsd,
            feeUsd = feeVal,
            netAmountUsd = netUsd,
            convertedAmount = converted,
            currencyCode = currency.code,
            exchangeRate = currency.exchangeRate,
            recipientName = recipientName,
            bankName = when (method) {
                PayoutMethodType.BANK_WIRE -> bankDetails.bankName
                PayoutMethodType.PAYPAL -> "PayPal Digital Wallet"
                PayoutMethodType.STRIPE_PAYOUT -> "Stripe Treasury / Connected Bank"
            },
            ibanOrAccount = destinationIdentifier,
            swiftBic = when (method) {
                PayoutMethodType.BANK_WIRE -> bankDetails.swiftBic
                PayoutMethodType.PAYPAL -> "PAYPAL"
                PayoutMethodType.STRIPE_PAYOUT -> "STRIPE"
            },
            routingNumber = if (method == PayoutMethodType.BANK_WIRE) bankDetails.routingNumber else "",
            intermediaryBank = if (method == PayoutMethodType.BANK_WIRE) bankDetails.intermediaryBank else "",
            country = if (method == PayoutMethodType.BANK_WIRE) bankDetails.country else currency.defaultCountry,
            clearingRail = when (method) {
                PayoutMethodType.BANK_WIRE -> "SEPA Target2 / SWIFT"
                PayoutMethodType.PAYPAL -> "PayPal Instant"
                PayoutMethodType.STRIPE_PAYOUT -> "Stripe ${_stripePayoutState.value.selectedSpeedMethod.uppercase()} Payout"
            },
            status = "COMPLETED",
            isSimulatedWire = false,
            timestamp = entity.timestamp,
            notes = notes ?: "Disbursed via ${method.displayName} to $destinationIdentifier"
        )

        _lastDisbursedPayoutReference.value = refCode

        repository.insert(entity)
        repository.insertLog(logEntity)
        repository.insertSalesTransaction(salesRecord)
        repository.insertPayoutWire(payoutWireRecord)

        // Sync to cloud Firestore when user is authenticated
        firestoreRepository?.let { firestoreRepo ->
            try {
                val net = (converted - feeVal).coerceAtLeast(0.0)
                val cloudRecord = com.example.data.FirestoreOwnerPayoutRecord(
                    userId = firestoreRepo.requireUserId(),
                    payoutId = refCode,
                    method = when (method) {
                        PayoutMethodType.BANK_WIRE -> "BANK_WIRE"
                        PayoutMethodType.PAYPAL -> "PAYPAL"
                        PayoutMethodType.STRIPE_PAYOUT -> "STRIPE_PAYOUT"
                    },
                    amount = converted,
                    fee = feeVal,
                    netAmount = net,
                    currency = currency.code,
                    recipientName = recipientName,
                    destinationSummary = destinationIdentifier,
                    reference = refCode,
                    status = "COMPLETED"
                )
                firestoreRepo.recordOwnerPayout(cloudRecord)
            } catch (ignored: Exception) {
                // Non-blocking fallback if local offline or unauthenticated
            }
        }

        return entity
    }

    fun disbursePayout(
        method: PayoutMethodType = _payoutConfig.value.selectedMethod,
        amountInUsd: Double,
        currencyCode: String = _selectedCurrency.value.code,
        recipientName: String = when (method) {
            PayoutMethodType.BANK_WIRE -> _payoutConfig.value.bankWire.accountHolderName
            PayoutMethodType.PAYPAL -> _payoutConfig.value.payPal.recipientName
            PayoutMethodType.STRIPE_PAYOUT -> _payoutConfig.value.bankWire.accountHolderName
        },
        destinationIdentifier: String = when (method) {
            PayoutMethodType.BANK_WIRE -> _payoutConfig.value.bankWire.accountNumberOrIban
            PayoutMethodType.PAYPAL -> _payoutConfig.value.payPal.paypalEmailOrId
            PayoutMethodType.STRIPE_PAYOUT -> stripePayoutGateway.resolvedConnectedAccountId()
                ?: _payoutConfig.value.bankWire.accountNumberOrIban
        },
        notes: String? = null,
        onSuccess: (TransactionEntity) -> Unit = {}
    ) {
        viewModelScope.launch {
            val entity = saveDisbursePayout(
                method = method,
                amountInUsd = amountInUsd,
                currencyCode = currencyCode,
                recipientName = recipientName,
                destinationIdentifier = destinationIdentifier,
                notes = notes
            )
            onSuccess(entity)
        }
    }

    // ==========================================
    // Live Stripe Payouts API Integration
    // ==========================================

    suspend fun verifyStripeConnection(): Boolean {
        val keyConfigured = stripePayoutGateway.isConfigured()
        _stripePayoutState.value = _stripePayoutState.value.copy(
            isKeyConfigured = keyConfigured,
            isPublishableKeyConfigured = stripePayoutGateway.isPublishableKeyConfigured(),
            isPublishableKeyMistakenForSecret = stripePayoutGateway.isPublishableKeyMistakenForSecret(),
            isLiveMode = stripePayoutGateway.isLiveKey(),
            environmentLabel = stripePayoutGateway.environmentLabel(),
            connectionHealth = if (keyConfigured) {
                StripeConnectionHealth.CHECKING
            } else if (stripePayoutGateway.isPublishableKeyMistakenForSecret()) {
                StripeConnectionHealth.ERROR
            } else {
                StripeConnectionHealth.KEY_REQUIRED
            },
            maskedKeyPreview = stripePayoutGateway.maskedKeyHint(),
            maskedPublishableKeyPreview = stripePayoutGateway.maskedPublishableKeyHint(),
            connectedAccountId = stripePayoutGateway.resolvedConnectedAccountId(),
            legacyManusDisconnected = stripePayoutGateway.isLegacyConnectDisconnected(),
            fitTrackModus = if (stripePayoutGateway.isLiveKey()) StripeFitTrackModus.LIVE else StripeHostConfig.fitTrackModus,
            hasLiveKeyParity = stripePayoutGateway.hasLiveKeyParity(),
            isCheckingConnection = true,
            isLoadingBalance = true,
            errorMessage = null
        )

        return when (val result = stripePayoutGateway.verifyConnection(limit = 15)) {
            is StripePayoutApiResult.MissingApiKey -> {
                _stripePayoutState.value = _stripePayoutState.value.copy(
                    connectionHealth = StripeConnectionHealth.KEY_REQUIRED,
                    isCheckingConnection = false,
                    isLoadingBalance = false,
                    errorMessage = result.message
                )
                false
            }
            is StripePayoutApiResult.ApiError -> {
                _stripePayoutState.value = _stripePayoutState.value.copy(
                    connectionHealth = StripeConnectionHealth.ERROR,
                    isCheckingConnection = false,
                    isLoadingBalance = false,
                    lastRequestId = StripePayoutClient.lastRequestId,
                    errorMessage = result.message
                )
                false
            }
            is StripePayoutApiResult.Success -> {
                val verification = result.data
                verification.recentPayouts.forEach { remote ->
                    persistRemoteStripePayoutToRoom(remote)
                }
                val acct = verification.accountInfo
                val remoteExternals = acct?.externalAccounts.orEmpty()
                val baseExternals = if (remoteExternals.isNotEmpty()) {
                    remoteExternals
                } else {
                    defaultEuroExternalAccounts()
                }
                val externals = (userAddedExternalAccounts + baseExternals).distinctBy { it.id }
                val currentSelectedDest = _stripePayoutState.value.selectedDestinationId
                val resolvedDest = if (currentSelectedDest != null && externals.any { it.id == currentSelectedDest }) {
                    currentSelectedDest
                } else {
                    externals.firstOrNull { it.isDefaultForCurrency }?.id ?: externals.firstOrNull()?.id
                }
                val resolvedDestCurrency = resolvedDest?.let { id ->
                    externals.firstOrNull { it.id == id }?.currencyCode?.uppercase()
                } ?: _stripePayoutState.value.selectedExternalAccountCurrencyCode
                val hasVerifiedEur = acct?.let {
                    remoteExternals.any { it.currencyCode.equals("EUR", ignoreCase = true) }
                }
                val resolvedHealth = if (verification.isRestrictedKey && acct == null) {
                    StripeConnectionHealth.RESTRICTED_CONNECTED
                } else {
                    StripeConnectionHealth.CONNECTED
                }
                val summaryMsg = if (acct != null) {
                    if (hasVerifiedEur == false) {
                        "Connected to ${acct.businessName} (${acct.accountId}) • No EUR external bank on Stripe (default ${acct.defaultCurrency}) • ${verification.latencyMs}ms"
                    } else {
                        "Connected to ${acct.businessName} (${acct.accountId}) • ${verification.latencyMs}ms"
                    }
                } else {
                    "Stripe API connected (${verification.recentPayouts.size} payouts, ${verification.latencyMs}ms)"
                }

                _stripePayoutState.value = _stripePayoutState.value.copy(
                    connectionHealth = resolvedHealth,
                    isCheckingConnection = false,
                    isLoadingBalance = false,
                    isLiveMode = verification.balanceSummary.livemode || stripePayoutGateway.isLiveKey(),
                    accountId = acct?.accountId ?: _stripePayoutState.value.accountId,
                    accountBusinessName = acct?.businessName ?: _stripePayoutState.value.accountBusinessName,
                    accountCountry = acct?.country ?: _stripePayoutState.value.accountCountry,
                    accountDefaultCurrency = acct?.defaultCurrency ?: _stripePayoutState.value.accountDefaultCurrency,
                    payoutsEnabled = acct?.payoutsEnabled ?: true,
                    chargesEnabled = acct?.chargesEnabled ?: true,
                    isRestrictedKey = verification.isRestrictedKey,
                    externalAccounts = externals,
                    selectedDestinationId = resolvedDest,
                    selectedExternalAccountCurrencyCode = resolvedDestCurrency,
                    availableBalances = verification.balanceSummary.available,
                    pendingBalances = verification.balanceSummary.pending,
                    remotePayouts = verification.recentPayouts.ifEmpty { _stripePayoutState.value.remotePayouts },
                    lastStripePayout = verification.recentPayouts.firstOrNull() ?: _stripePayoutState.value.lastStripePayout,
                    lastLatencyMs = verification.latencyMs,
                    lastRequestId = verification.requestId,
                    statusMessage = summaryMsg,
                    errorMessage = null,
                    lastSyncedEpochMs = System.currentTimeMillis(),
                    legacyManusDisconnected = stripePayoutGateway.isLegacyConnectDisconnected(),
                    fitTrackModus = if (verification.balanceSummary.livemode || stripePayoutGateway.isLiveKey()) {
                        StripeFitTrackModus.LIVE
                    } else {
                        StripeHostConfig.fitTrackModus
                    },
                    hasLiveKeyParity = stripePayoutGateway.hasLiveKeyParity(),
                    hasVerifiedRemoteEurAccount = hasVerifiedEur
                )
                true
            }
        }
    }

    fun triggerVerifyStripeConnection() {
        viewModelScope.launch {
            verifyStripeConnection()
        }
    }

    suspend fun syncStripeBalanceAndPayouts(): Boolean {
        return verifyStripeConnection()
    }

    fun refreshStripeBalanceAndPayouts() {
        viewModelScope.launch {
            verifyStripeConnection()
        }
    }

    suspend fun submitLiveStripePayout(
        amountInUsd: Double,
        currencyCode: String = _selectedCurrency.value.code,
        speedMethod: String = _stripePayoutState.value.selectedSpeedMethod,
        destinationId: String? = _stripePayoutState.value.selectedDestinationId,
        description: String? = null
    ): StripePayoutApiResult<StripePayoutItem> {
        val currency = findAnyCurrencyInfo(currencyCode)
        val fxRate = _liveRateMap.value[currency.code] ?: currency.exchangeRate
        val targetMajorAmount = amountInUsd * fxRate
        val startedAtMs = System.currentTimeMillis()

        _stripePayoutState.value = _stripePayoutState.value.copy(
            isSubmittingPayout = true,
            errorMessage = null,
            statusMessage = null
        )

        val descriptor = if (speedMethod.equals("instant", ignoreCase = true)) {
            "GLABA PRO"
        } else {
            "GLOBALMARKET PRO"
        }
        val result = stripePayoutGateway.createPayout(
            majorAmount = targetMajorAmount,
            currencyCode = currency.code,
            speedMethod = speedMethod,
            destinationId = destinationId,
            description = description ?: "GlobalMarket Pro Owner Payout (${currency.code})",
            statementDescriptor = descriptor,
            idempotencyKey = "gm_po_${System.currentTimeMillis()}_${(100..999).random()}"
        )
        val latencyMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L)

        return when (result) {
            is StripePayoutApiResult.Success -> {
                val created = result.data
                persistCreatedStripePayout(
                    stripePayout = created,
                    grossUsd = amountInUsd,
                    fxRate = fxRate,
                    country = currency.defaultCountry
                )
                val refreshedBalance = (stripePayoutGateway.fetchBalance() as? StripePayoutApiResult.Success)?.data
                val updatedRemote = listOf(created) + _stripePayoutState.value.remotePayouts.filterNot { it.id == created.id }
                _stripePayoutState.value = _stripePayoutState.value.copy(
                    connectionHealth = if (_stripePayoutState.value.isRestrictedKey) {
                        StripeConnectionHealth.RESTRICTED_CONNECTED
                    } else {
                        StripeConnectionHealth.CONNECTED
                    },
                    isSubmittingPayout = false,
                    availableBalances = refreshedBalance?.available ?: _stripePayoutState.value.availableBalances,
                    pendingBalances = refreshedBalance?.pending ?: _stripePayoutState.value.pendingBalances,
                    remotePayouts = updatedRemote,
                    lastStripePayout = created,
                    lastLatencyMs = latencyMs,
                    lastRequestId = StripePayoutClient.lastRequestId,
                    statusMessage = "Stripe payout ${created.id} submitted (${created.status.uppercase()})",
                    errorMessage = null,
                    lastSyncedEpochMs = System.currentTimeMillis()
                )
                result
            }
            is StripePayoutApiResult.MissingApiKey -> {
                _stripePayoutState.value = _stripePayoutState.value.copy(
                    connectionHealth = StripeConnectionHealth.KEY_REQUIRED,
                    isSubmittingPayout = false,
                    errorMessage = result.message
                )
                result
            }
            is StripePayoutApiResult.ApiError -> {
                _stripePayoutState.value = _stripePayoutState.value.copy(
                    connectionHealth = if (result.httpCode == 401 || result.stripeErrorCode == "publishable_key_used_as_secret") {
                        StripeConnectionHealth.ERROR
                    } else {
                        _stripePayoutState.value.connectionHealth
                    },
                    isSubmittingPayout = false,
                    lastRequestId = StripePayoutClient.lastRequestId,
                    errorMessage = result.message
                )
                result
            }
        }
    }

    fun executeLiveStripePayout(
        amountInUsd: Double,
        currencyCode: String = _selectedCurrency.value.code,
        speedMethod: String = _stripePayoutState.value.selectedSpeedMethod,
        description: String? = null,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            when (val res = submitLiveStripePayout(amountInUsd, currencyCode, speedMethod, description = description)) {
                is StripePayoutApiResult.Success -> {
                    onResult(true, "Stripe payout ${res.data.id} (${res.data.status.uppercase()}) saved to Room ledger.")
                }
                is StripePayoutApiResult.MissingApiKey -> {
                    onResult(false, res.message)
                }
                is StripePayoutApiResult.ApiError -> {
                    onResult(false, res.message)
                }
            }
        }
    }

    suspend fun cancelStripePayoutById(payoutId: String): StripePayoutApiResult<StripePayoutItem> {
        _stripePayoutState.value = _stripePayoutState.value.copy(
            isCancelingPayoutId = payoutId,
            errorMessage = null
        )
        val result = stripePayoutGateway.cancelPayout(payoutId)
        return when (result) {
            is StripePayoutApiResult.Success -> {
                val updated = result.data
                val mappedStatus = StripePayoutGateway.mapStripeStatusToRoomStatus(updated.status)
                val existing = repository.getPayoutWireByReference(payoutId).first()
                if (existing != null) {
                    repository.updatePayoutWire(
                        existing.copy(status = mappedStatus)
                    )
                }
                firestoreRepository?.let { firestoreRepo ->
                    try {
                        firestoreRepo.updateOwnerPayoutStatus(payoutId, mappedStatus)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {}
                }
                val updatedList = _stripePayoutState.value.remotePayouts.map {
                    if (it.id == payoutId) updated else it
                }
                _stripePayoutState.value = _stripePayoutState.value.copy(
                    isCancelingPayoutId = null,
                    remotePayouts = updatedList,
                    statusMessage = "Stripe payout $payoutId canceled",
                    errorMessage = null
                )
                result
            }
            is StripePayoutApiResult.MissingApiKey -> {
                _stripePayoutState.value = _stripePayoutState.value.copy(
                    isCancelingPayoutId = null,
                    errorMessage = result.message
                )
                result
            }
            is StripePayoutApiResult.ApiError -> {
                _stripePayoutState.value = _stripePayoutState.value.copy(
                    isCancelingPayoutId = null,
                    errorMessage = result.message
                )
                result
            }
        }
    }

    fun cancelPendingStripePayout(
        payoutId: String,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            when (val res = cancelStripePayoutById(payoutId)) {
                is StripePayoutApiResult.Success -> onResult(true, "Canceled Stripe payout ${res.data.id}")
                is StripePayoutApiResult.MissingApiKey -> onResult(false, res.message)
                is StripePayoutApiResult.ApiError -> onResult(false, res.message)
            }
        }
    }

    private suspend fun persistCreatedStripePayout(
        stripePayout: StripePayoutItem,
        grossUsd: Double,
        fxRate: Double,
        country: String
    ) {
        val feeUsd = if (stripePayout.method.equals("instant", ignoreCase = true)) {
            (grossUsd * 0.01).coerceAtLeast(0.50)
        } else {
            0.0
        }
        val netUsd = (grossUsd - feeUsd).coerceAtLeast(0.0)
        val recipient = _payoutConfig.value.bankWire.accountHolderName
        val destination = stripePayout.destination
            ?: stripePayoutGateway.resolvedConnectedAccountId()
            ?: _payoutConfig.value.bankWire.accountNumberOrIban
        val roomStatus = StripePayoutGateway.mapStripeStatusToRoomStatus(stripePayout.status)
        val clearingRail = "Stripe ${stripePayout.method.uppercase()} (${stripePayout.payoutType})"

        val txEntity = TransactionEntity(
            amountInUsd = grossUsd,
            targetCurrency = stripePayout.currencyCode,
            convertedAmount = stripePayout.majorAmount,
            customerName = "Stripe Payout: $recipient",
            country = country,
            timestamp = stripePayout.createdEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
            stripeSubscriptionId = stripePayout.id
        )

        val logEntity = TransactionLogEntity(
            logType = "PAYOUT",
            title = "Stripe Live Payout (${stripePayout.method.uppercase()})",
            barcodeOrRawValue = destination,
            barcodeFormat = "STRIPE_PAYOUT",
            amount = stripePayout.majorAmount,
            currencyCode = stripePayout.currencyCode,
            amountInUsd = grossUsd,
            customerOrRecipient = recipient,
            country = country,
            paymentMethod = clearingRail,
            status = roomStatus,
            referenceCode = stripePayout.id,
            notes = stripePayout.description ?: "Stripe live payout via API v1/payouts"
        )

        val salesEntity = SalesTransactionEntity(
            transactionReference = stripePayout.id,
            customerName = "Stripe Payout: $recipient",
            subtotalAmount = stripePayout.majorAmount,
            taxAmount = 0.0,
            discountAmount = 0.0,
            totalAmount = stripePayout.majorAmount,
            currency = stripePayout.currencyCode,
            amountInUsd = grossUsd,
            exchangeRate = fxRate,
            paymentMethod = clearingRail,
            paymentStatus = roomStatus,
            terminalId = "STRIPE-PAYOUT-API",
            cashierName = "Stripe Live Gateway",
            itemCount = 1,
            itemsSummary = "Stripe ${stripePayout.method} payout (${stripePayout.id})",
            receiptNumber = "REC-${stripePayout.id}",
            notes = stripePayout.description
        )

        val wireEntity = PayoutWireEntity(
            referenceCode = stripePayout.id,
            transactionType = "PROCESSED_PAYOUT",
            method = "STRIPE_PAYOUT",
            grossAmountUsd = grossUsd,
            feeUsd = feeUsd,
            netAmountUsd = netUsd,
            convertedAmount = stripePayout.majorAmount,
            currencyCode = stripePayout.currencyCode,
            exchangeRate = fxRate,
            recipientName = recipient,
            bankName = if (stripePayout.payoutType == "card") "Stripe Instant Debit Card" else "Stripe Connected Bank",
            ibanOrAccount = destination,
            swiftBic = "STRIPE",
            routingNumber = stripePayoutGateway.resolvedConnectedAccountId().orEmpty(),
            country = country,
            clearingRail = clearingRail,
            status = roomStatus,
            isSimulatedWire = false,
            timestamp = stripePayout.createdEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
            notes = stripePayout.description ?: "Live Stripe Payout (${stripePayout.status})"
        )

        _lastDisbursedPayoutReference.value = stripePayout.id
        repository.insert(txEntity)
        repository.insertLog(logEntity)
        repository.insertSalesTransaction(salesEntity)
        repository.insertPayoutWire(wireEntity)

        firestoreRepository?.let { firestoreRepo ->
            try {
                firestoreRepo.recordOwnerPayout(
                    FirestoreOwnerPayoutRecord(
                        userId = firestoreRepo.requireUserId(),
                        payoutId = stripePayout.id,
                        method = "STRIPE_PAYOUT",
                        amount = stripePayout.majorAmount,
                        fee = feeUsd,
                        netAmount = netUsd,
                        currency = stripePayout.currencyCode,
                        recipientName = recipient,
                        destinationSummary = destination,
                        reference = stripePayout.id,
                        status = roomStatus
                    )
                )
            } catch (_: Exception) {}
        }
    }

    private suspend fun persistRemoteStripePayoutToRoom(remote: StripePayoutItem) {
        val roomStatus = StripePayoutGateway.mapStripeStatusToRoomStatus(remote.status)
        val existing = repository.getPayoutWireByReference(remote.id).first()
        if (existing != null) {
            if (existing.status != roomStatus) {
                repository.updatePayoutWire(existing.copy(status = roomStatus))
                syncPayoutStatusToFirestore(existing.copy(status = roomStatus), roomStatus)
            }
            return
        }

        val fxRate = _liveRateMap.value[remote.currencyCode]
            ?: currencies.find { it.code.equals(remote.currencyCode, ignoreCase = true) }?.exchangeRate
            ?: 1.0
        val grossUsd = if (fxRate > 0.0) remote.majorAmount / fxRate else remote.majorAmount
        val feeUsd = if (remote.method.equals("instant", ignoreCase = true)) {
            (grossUsd * 0.01).coerceAtLeast(0.50)
        } else {
            0.0
        }
        val netUsd = (grossUsd - feeUsd).coerceAtLeast(0.0)

        repository.insertPayoutWire(
            PayoutWireEntity(
                referenceCode = remote.id,
                transactionType = "PROCESSED_PAYOUT",
                method = "STRIPE_PAYOUT",
                grossAmountUsd = grossUsd,
                feeUsd = feeUsd,
                netAmountUsd = netUsd,
                convertedAmount = remote.majorAmount,
                currencyCode = remote.currencyCode,
                exchangeRate = fxRate,
                recipientName = _payoutConfig.value.bankWire.accountHolderName,
                bankName = if (remote.payoutType == "card") "Stripe Instant Debit Card" else "Stripe Connected Bank",
                ibanOrAccount = remote.destination ?: _payoutConfig.value.bankWire.accountNumberOrIban,
                swiftBic = "STRIPE",
                routingNumber = stripePayoutGateway.resolvedConnectedAccountId().orEmpty(),
                country = _payoutConfig.value.bankWire.country,
                clearingRail = "Stripe ${remote.method.uppercase()} (${remote.payoutType})",
                status = roomStatus,
                isSimulatedWire = false,
                timestamp = remote.createdEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                notes = remote.description ?: "Synced from Stripe API (${remote.status})"
            )
        )
    }

    suspend fun saveSimulatedBankWire(
        amountInUsd: Double,
        currencyCode: String = "EUR",
        method: String = "SEPA_INSTANT",
        clearingRail: String = "iDEAL / SEPA Instant",
        recipientName: String = _payoutConfig.value.bankWire.accountHolderName,
        bankName: String = _payoutConfig.value.bankWire.bankName,
        ibanOrAccount: String = _payoutConfig.value.bankWire.accountNumberOrIban,
        swiftBic: String = _payoutConfig.value.bankWire.swiftBic,
        country: String = _payoutConfig.value.bankWire.country,
        notes: String? = null
    ): PayoutWireEntity {
        val currency = currencies.find { it.code.equals(currencyCode, ignoreCase = true) } ?: _selectedCurrency.value
        val rate = _liveRateMap.value[currency.code] ?: currency.exchangeRate
        val converted = amountInUsd * rate
        val feeVal = if (method == "IDEAL" || method == "SEPA_INSTANT") 0.35 else 15.00
        val netUsd = (amountInUsd - feeVal).coerceAtLeast(0.0)
        val prefix = when (method.uppercase()) {
            "IDEAL" -> "SIM-IDL"
            "SEPA_INSTANT" -> "SIM-SEPA"
            else -> "SIM-WIRE"
        }
        val refCode = "$prefix-${(100000..999999).random()}"
        val now = System.currentTimeMillis()

        val wireEntity = PayoutWireEntity(
            referenceCode = refCode,
            transactionType = "SIMULATED_BANK_WIRE",
            method = method,
            grossAmountUsd = amountInUsd,
            feeUsd = feeVal,
            netAmountUsd = netUsd,
            convertedAmount = converted,
            currencyCode = currency.code,
            exchangeRate = rate,
            recipientName = recipientName,
            bankName = bankName,
            ibanOrAccount = ibanOrAccount,
            swiftBic = swiftBic,
            routingNumber = _payoutConfig.value.bankWire.routingNumber,
            intermediaryBank = _payoutConfig.value.bankWire.intermediaryBank,
            country = country,
            clearingRail = clearingRail,
            status = "SETTLED",
            isSimulatedWire = true,
            timestamp = now,
            notes = notes ?: "Simulated $clearingRail wire to $bankName ($ibanOrAccount)"
        )

        val logEntity = TransactionLogEntity(
            logType = "PAYOUT",
            title = "Simulated Bank Wire ($clearingRail)",
            barcodeOrRawValue = ibanOrAccount,
            barcodeFormat = method,
            amount = converted,
            currencyCode = currency.code,
            amountInUsd = amountInUsd,
            customerOrRecipient = recipientName,
            country = country,
            paymentMethod = clearingRail,
            status = "SETTLED",
            referenceCode = refCode,
            notes = wireEntity.notes
        )

        _lastDisbursedPayoutReference.value = refCode
        val insertedId = repository.insertPayoutWire(wireEntity)
        repository.insertLog(logEntity)

        firestoreRepository?.let { firestoreRepo ->
            try {
                firestoreRepo.recordTransactionLog(
                    FirestoreCloudTransactionLog(
                        userId = firestoreRepo.requireUserId(),
                        logId = refCode,
                        logType = "PAYOUT",
                        title = "Simulated $clearingRail Wire",
                        amount = converted,
                        currencyCode = currency.code,
                        referenceCode = refCode,
                        customerOrRecipient = recipientName,
                        status = "SETTLED"
                    )
                )
            } catch (_: Exception) {}
        }

        return wireEntity.copy(id = insertedId)
    }

    fun simulateBankWireTransfer(
        amountInUsd: Double,
        currencyCode: String = "EUR",
        method: String = "SEPA_INSTANT",
        clearingRail: String = "iDEAL / SEPA Instant",
        recipientName: String = _payoutConfig.value.bankWire.accountHolderName,
        bankName: String = _payoutConfig.value.bankWire.bankName,
        ibanOrAccount: String = _payoutConfig.value.bankWire.accountNumberOrIban,
        swiftBic: String = _payoutConfig.value.bankWire.swiftBic,
        country: String = _payoutConfig.value.bankWire.country,
        notes: String? = null,
        onSuccess: (PayoutWireEntity) -> Unit = {}
    ) {
        viewModelScope.launch {
            val saved = saveSimulatedBankWire(
                amountInUsd = amountInUsd,
                currencyCode = currencyCode,
                method = method,
                clearingRail = clearingRail,
                recipientName = recipientName,
                bankName = bankName,
                ibanOrAccount = ibanOrAccount,
                swiftBic = swiftBic,
                country = country,
                notes = notes
            )
            onSuccess(saved)
        }
    }

    fun updatePayoutWireStatus(id: Long, newStatus: String) {
        viewModelScope.launch {
            val normalizedStatus = newStatus.uppercase()
            repository.updatePayoutWireStatus(id, normalizedStatus)
            val updatedEntity = repository.getPayoutWireById(id).first()
            if (updatedEntity != null) {
                syncPayoutStatusToFirestore(updatedEntity, normalizedStatus)
            }
        }
    }

    private suspend fun syncPayoutStatusToFirestore(entity: PayoutWireEntity, newStatus: String) {
        val firestoreRepo = firestoreRepository ?: return
        try {
            val updateRes = firestoreRepo.updateOwnerPayoutStatus(entity.referenceCode, newStatus)
            if (updateRes.isFailure) {
                // If document wasn't created in Firestore yet, upsert it so real-time stream reflects it
                val uid = firestoreRepo.requireUserId()
                firestoreRepo.recordOwnerPayout(
                    FirestoreOwnerPayoutRecord(
                        userId = uid,
                        payoutId = entity.referenceCode,
                        method = entity.method,
                        amount = entity.convertedAmount.takeIf { it > 0.0 } ?: entity.grossAmountUsd.coerceAtLeast(0.01),
                        fee = entity.feeUsd,
                        netAmount = entity.netAmountUsd,
                        currency = entity.currencyCode,
                        recipientName = entity.recipientName.ifBlank { _payoutConfig.value.bankWire.accountHolderName },
                        destinationSummary = entity.ibanOrAccount,
                        reference = entity.referenceCode,
                        status = newStatus
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {}
    }

    fun deletePayoutWireRecord(record: PayoutWireEntity) {
        viewModelScope.launch {
            repository.deletePayoutWire(record)
        }
    }

    fun clearAllPayoutWires() {
        viewModelScope.launch {
            repository.clearAllPayoutWires()
        }
    }

    // ==========================================
    // Sales Terminal Inventory & Scanned SKU Cart
    // ==========================================
    val inventoryProducts: StateFlow<List<InventoryProductEntity>> = repository.allInventoryProducts
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _terminalCartItems = MutableStateFlow<List<TerminalCartItem>>(emptyList())
    val terminalCartItems: StateFlow<List<TerminalCartItem>> = _terminalCartItems.asStateFlow()

    fun resolveScannedQrOrBarcode(
        rawPayload: String,
        format: Int = com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE,
        forcedPayout: Boolean? = null
    ): ResolvedSkuScan {
        return ProductSkuQrResolver.resolve(
            rawPayload = rawPayload,
            format = format,
            catalog = inventoryProducts.value,
            forcedPayout = forcedPayout
        )
    }

    fun addResolvedSkuToTerminal(
        resolved: ResolvedSkuScan,
        quantityToAdd: Int = resolved.quantity,
        source: String = "qr_scanner"
    ) {
        val qty = quantityToAdd.coerceIn(1, 999)
        val current = _terminalCartItems.value.toMutableList()
        val existingIdx = current.indexOfFirst { it.sku.equals(resolved.sku, ignoreCase = true) }
        if (existingIdx >= 0) {
            val existing = current[existingIdx]
            val updatedQty = (existing.quantity + qty).coerceAtMost(999)
            current[existingIdx] = existing.copy(
                quantity = updatedQty,
                unitPriceUsd = resolved.unitPriceUsd,
                lastAddedTimestamp = System.currentTimeMillis()
            )
        } else {
            current.add(
                0,
                TerminalCartItem(
                    sku = resolved.sku,
                    barcode = resolved.barcode,
                    name = resolved.productName,
                    category = resolved.category,
                    unitPriceUsd = resolved.unitPriceUsd,
                    quantity = qty,
                    availableStock = resolved.availableStock,
                    inventoryProductId = resolved.inventoryProductId,
                    isCatalogMatch = resolved.isCatalogMatch
                )
            )
        }
        _terminalCartItems.value = current
        syncTerminalAmountFromCart(current)
        analyticsLogger.logSkuAddedToTerminal(
            sku = resolved.sku,
            category = resolved.category,
            quantity = qty,
            unitPriceUsd = resolved.unitPriceUsd,
            isCatalogMatch = resolved.isCatalogMatch,
            source = source
        )
    }

    fun addInventoryProductToTerminal(
        product: InventoryProductEntity,
        quantityToAdd: Int = 1
    ) {
        val resolved = ResolvedSkuScan(
            sku = product.sku,
            barcode = product.barcode.ifBlank { product.sku },
            rawPayload = product.sku,
            formatName = "SKU",
            productName = product.name,
            category = product.category,
            unitPriceUsd = product.price,
            currencyCode = product.currency,
            quantity = quantityToAdd,
            availableStock = product.stockQuantity,
            inventoryProductId = product.id,
            isCatalogMatch = true
        )
        addResolvedSkuToTerminal(resolved, quantityToAdd, source = "quick_chip")
    }

    fun addSkuCodeToTerminal(
        rawSkuOrQr: String,
        quantityToAdd: Int = 1
    ): ResolvedSkuScan {
        val resolved = resolveScannedQrOrBarcode(rawPayload = rawSkuOrQr)
        addResolvedSkuToTerminal(
            resolved = resolved,
            quantityToAdd = quantityToAdd.coerceAtLeast(resolved.quantity),
            source = "sku_code_entry"
        )
        return resolved
    }

    fun updateTerminalCartQuantity(sku: String, newQuantity: Int) {
        val current = _terminalCartItems.value.toMutableList()
        val idx = current.indexOfFirst { it.sku.equals(sku, ignoreCase = true) }
        if (idx < 0) return
        if (newQuantity <= 0) {
            current.removeAt(idx)
            analyticsLogger.logCartItemRemoved(sku)
        } else {
            val clampedQty = newQuantity.coerceAtMost(999)
            current[idx] = current[idx].copy(quantity = clampedQty)
            analyticsLogger.logCartQuantityUpdated(sku, clampedQty)
        }
        _terminalCartItems.value = current
        syncTerminalAmountFromCart(current)
    }

    fun removeTerminalCartItem(sku: String) {
        val updated = _terminalCartItems.value.filterNot { it.sku.equals(sku, ignoreCase = true) }
        _terminalCartItems.value = updated
        syncTerminalAmountFromCart(updated)
        analyticsLogger.logCartItemRemoved(sku)
    }

    fun clearTerminalCart() {
        val snapshot = _terminalCartItems.value
        _terminalCartItems.value = emptyList()
        if (snapshot.isNotEmpty()) {
            analyticsLogger.logCartCleared(
                itemCount = snapshot.sumOf { it.quantity },
                subtotalUsd = snapshot.sumOf { it.lineSubtotalUsd }
            )
        }
    }

    fun saveCustomSkuToInventoryAndAdd(
        sku: String,
        name: String,
        priceUsd: Double,
        category: String = "Retail Item",
        quantity: Int = 1,
        onSaved: (InventoryProductEntity) -> Unit = {}
    ) {
        val cleanSku = sku.trim().uppercase(java.util.Locale.US).ifBlank { "SKU-${(1000..9999).random()}" }
        val cleanName = name.trim().ifBlank { "Custom Product ($cleanSku)" }
        val validPrice = priceUsd.coerceAtLeast(0.01)
        viewModelScope.launch {
            val entity = InventoryProductEntity(
                sku = cleanSku,
                barcode = cleanSku,
                name = cleanName,
                category = category,
                price = validPrice,
                currency = "USD",
                stockQuantity = 25,
                description = "Added via CameraX & ML Kit QR Scanner"
            )
            val newId = repository.insertInventoryProduct(entity) ?: 0L
            val savedEntity = if (newId > 0L) entity.copy(id = newId) else entity
            addInventoryProductToTerminal(savedEntity, quantity)
            onSaved(savedEntity)
        }
    }

    private fun syncTerminalAmountFromCart(items: List<TerminalCartItem>) {
        if (items.isNotEmpty()) {
            val subtotal = items.sumOf { it.lineSubtotalUsd }
            _amountUsd.value = String.format(java.util.Locale.US, "%.2f", subtotal)
        }
    }

    private fun buildCartSummarySuffix(items: List<TerminalCartItem>): String {
        if (items.isEmpty()) return ""
        return items.joinToString(", ") { "${it.sku} x${it.quantity}" }
    }

    private suspend fun commitTerminalCartSettlement(items: List<TerminalCartItem>) {
        if (items.isEmpty()) return
        items.forEach { item ->
            item.inventoryProductId?.let { productId ->
                repository.decrementStock(productId, item.quantity)
            }
        }
        _terminalCartItems.value = emptyList()
    }

    fun loadBarcodeIntoTerminal(
        amountInUsd: Double,
        currencyCode: String
    ) {
        _amountUsd.value = String.format(java.util.Locale.US, "%.2f", amountInUsd)
        val found = currencies.find { it.code.equals(currencyCode, ignoreCase = true) }
        if (found != null) {
            selectCurrency(found)
        }
        _selectedTab.value = 0
    }

    private val _selectedCampaign = MutableStateFlow(marketingCampaigns[0])
    val selectedCampaign: StateFlow<MarketingCampaign> = _selectedCampaign.asStateFlow()

    // Form inputs
    val cardHolderName = MutableStateFlow("")
    val cardNumber = MutableStateFlow("")
    val expiryDate = MutableStateFlow("")
    val cvv = MutableStateFlow("")
    val selectedCountry = MutableStateFlow("United States")

    // Database source
    val transactions: StateFlow<List<TransactionEntity>> = repository.allTransactions
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Transaction Logs source (Scanned Items & Payments)
    val transactionLogs: StateFlow<List<TransactionLogEntity>> = repository.allLogs
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val scannedItemLogs: StateFlow<List<TransactionLogEntity>> = repository.scannedItemLogs
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val paymentLogs: StateFlow<List<TransactionLogEntity>> = repository.paymentLogs
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val scannedItemCount: StateFlow<Int> = repository.scannedItemCount
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    val paymentCount: StateFlow<Int> = repository.paymentCount
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    // Scanned Products Persistence (Room Database)
    val scannedProducts: StateFlow<List<ScannedProductEntity>> = repository.allScannedProducts
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val scannedProductCount: StateFlow<Int> = repository.scannedProductCount
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    // Transaction History Records Persistence (Room Database)
    val transactionHistoryRecords: StateFlow<List<TransactionHistoryEntity>> = repository.allHistoryRecords
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val transactionHistoryCount: StateFlow<Int> = repository.historyCount
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    fun recordTransactionHistory(
        amount: Double,
        currency: String,
        date: Long = System.currentTimeMillis(),
        description: String = "",
        type: String = "PAYMENT",
        status: String = "COMPLETED",
        category: String = "General",
        notes: String? = null
    ) {
        viewModelScope.launch {
            repository.insertHistoryRecord(
                TransactionHistoryEntity(
                    date = date,
                    amount = amount,
                    currency = currency,
                    description = description,
                    type = type,
                    status = status,
                    category = category,
                    notes = notes
                )
            )
        }
    }

    fun deleteTransactionHistoryRecord(record: TransactionHistoryEntity) {
        viewModelScope.launch {
            repository.deleteHistoryRecord(record)
        }
    }

    fun clearAllTransactionHistory() {
        viewModelScope.launch {
            repository.clearAllHistoryRecords()
        }
    }

    // ==========================================
    // Sales Transaction History (Room Database)
    // ==========================================
    val salesTransactions: StateFlow<List<SalesTransactionEntity>> = repository.allSalesTransactions
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val terminalLogs: StateFlow<List<TerminalTransactionLogEntity>> = repository.allTerminalLogs
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val totalSalesCount: StateFlow<Int> = repository.totalSalesCount
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    val totalGrossSales: StateFlow<Double?> = repository.totalGrossSales
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0.0
        )

    val totalSalesInUsd: StateFlow<Double?> = repository.totalSalesInUsd
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0.0
        )

    val averageOrderValueUsd: StateFlow<Double?> = repository.averageOrderValueUsd
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0.0
        )

    fun recordSalesTransaction(
        transactionReference: String,
        customerName: String = "Walk-in Customer",
        customerEmail: String? = null,
        subtotalAmount: Double = 0.0,
        taxAmount: Double = 0.0,
        discountAmount: Double = 0.0,
        totalAmount: Double = 0.0,
        currency: String = "USD",
        amountInUsd: Double = 0.0,
        exchangeRate: Double = 1.0,
        paymentMethod: String = "CARD",
        paymentStatus: String = "COMPLETED",
        terminalId: String = "POS-TERM-01",
        cashierName: String = "Cashier",
        itemCount: Int = 1,
        itemsSummary: String = "",
        receiptNumber: String = "",
        notes: String? = null,
        timestamp: Long = System.currentTimeMillis()
    ) {
        viewModelScope.launch {
            repository.insertSalesTransaction(
                SalesTransactionEntity(
                    transactionReference = transactionReference,
                    timestamp = timestamp,
                    customerName = customerName,
                    customerEmail = customerEmail,
                    subtotalAmount = subtotalAmount,
                    taxAmount = taxAmount,
                    discountAmount = discountAmount,
                    totalAmount = totalAmount,
                    currency = currency,
                    amountInUsd = amountInUsd,
                    exchangeRate = exchangeRate,
                    paymentMethod = paymentMethod,
                    paymentStatus = paymentStatus,
                    terminalId = terminalId,
                    cashierName = cashierName,
                    itemCount = itemCount,
                    itemsSummary = itemsSummary,
                    receiptNumber = receiptNumber,
                    notes = notes
                )
            )
        }
    }

    fun deleteSalesTransaction(transaction: SalesTransactionEntity) {
        viewModelScope.launch {
            repository.deleteSalesTransaction(transaction)
        }
    }

    fun clearAllSalesTransactions() {
        viewModelScope.launch {
            repository.clearAllSalesTransactions()
        }
    }

    // ==========================================
    // Processed Payouts & Simulated Bank Wire History (Room Database)
    // ==========================================
    val payoutWireHistory: StateFlow<List<PayoutWireEntity>> = repository.allPayoutWireHistory
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val processedPayouts: StateFlow<List<PayoutWireEntity>> = repository.processedPayouts
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val simulatedBankWires: StateFlow<List<PayoutWireEntity>> = repository.simulatedBankWires
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val totalPayoutWireCount: StateFlow<Int> = repository.totalPayoutWireCount
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    val totalPayoutWireNetDisbursedUsd: StateFlow<Double?> = repository.totalPayoutWireNetDisbursedUsd
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0.0
        )

    // ==========================================
    // Real-Time Cloud Firestore Payout Status Listener
    // ==========================================
    private val firestoreListenerTrigger = MutableStateFlow(0)
    private val isSigningOut = MutableStateFlow(false)
    private val _cloudSyncError = MutableStateFlow<String?>(null)
    val cloudSyncError: StateFlow<String?> = _cloudSyncError.asStateFlow()
    private val lastObservedCloudStatuses = mutableMapOf<String, String>()
    private var hasReceivedInitialCloudSnapshot = false

    fun clearCloudSyncError() {
        _cloudSyncError.value = null
    }

    fun prepareForSignOut() {
        isSigningOut.value = true
        if (_simulatorSecurityState.value.isBiometricGuardEnabled) {
            _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
                isLocked = true,
                errorMessage = null
            )
        }
    }

    fun retryFirestorePayoutListener() {
        isSigningOut.value = false
        firestoreListenerTrigger.value += 1
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val firestorePayoutStreamState: StateFlow<FirestorePayoutStreamState> =
        combine(firestoreListenerTrigger, isSigningOut) { trigger, signingOut ->
            trigger to signingOut
        }
            .flatMapLatest { (trigger, signingOut) ->
                val repo = firestoreRepository
                if (repo == null || signingOut) {
                    flowOf(FirestorePayoutStreamState.Unavailable)
                } else {
                    repo.observeOwnerPayouts()
                        .onEach { cloudRecords ->
                            syncCloudPayoutRecordsToRoom(cloudRecords)
                        }
                        .map<List<FirestoreOwnerPayoutRecord>, FirestorePayoutStreamState> { cloudRecords ->
                            val transitionBanner = if (hasReceivedInitialCloudSnapshot) {
                                cloudRecords.firstNotNullOfOrNull { record ->
                                    val prev = lastObservedCloudStatuses[record.payoutId]
                                    val next = record.status.uppercase()
                                    if (prev != null && !prev.equals(next, ignoreCase = true)) {
                                        "${record.payoutId}: $prev → $next"
                                    } else if (prev == null) {
                                        "${record.payoutId}: $next"
                                    } else {
                                        null
                                    }
                                }
                            } else {
                                null
                            }
                            hasReceivedInitialCloudSnapshot = true
                            lastObservedCloudStatuses.clear()
                            cloudRecords.forEach { record ->
                                lastObservedCloudStatuses[record.payoutId] = record.status.uppercase()
                            }
                            FirestorePayoutStreamState.Live(
                                payouts = cloudRecords,
                                lastEventEpochMs = System.currentTimeMillis(),
                                latestStatusChange = transitionBanner
                            )
                        }
                        .onStart {
                            if (trigger > 0) {
                                emit(FirestorePayoutStreamState.Connecting)
                            }
                        }
                        .catch { error ->
                            val firestoreError = generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                            if (firestoreError == null && error is CancellationException) throw error
                            val rootError = firestoreError ?: error
                            emit(
                                FirestorePayoutStreamState.Error(
                                    rootError.message ?: "Failed to monitor real-time payout status"
                                )
                            )
                        }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = if (firestoreRepository == null) {
                    FirestorePayoutStreamState.Unavailable
                } else {
                    FirestorePayoutStreamState.Connecting
                }
            )

    private suspend fun syncCloudPayoutRecordsToRoom(cloudRecords: List<FirestoreOwnerPayoutRecord>) {
        for (cloud in cloudRecords) {
            val payoutRef = cloud.payoutId.ifBlank { cloud.reference }.ifBlank { continue }
            val normalizedStatus = cloud.status.uppercase()
            val existing = repository.getPayoutWireByReference(payoutRef).first()
            if (existing != null) {
                if (!existing.status.equals(normalizedStatus, ignoreCase = true)) {
                    repository.updatePayoutWire(existing.copy(status = normalizedStatus))
                }
            } else {
                val fxRate = _liveRateMap.value[cloud.currency.uppercase()]
                    ?: currencies.find { it.code.equals(cloud.currency, ignoreCase = true) }?.exchangeRate
                    ?: 1.0
                val grossUsd = if (fxRate > 0.0) cloud.amount / fxRate else cloud.amount
                val feeUsd = if (fxRate > 0.0) cloud.fee / fxRate else cloud.fee
                val netUsd = if (fxRate > 0.0) cloud.netAmount / fxRate else cloud.netAmount
                val isSimulated = cloud.method.equals("IDEAL", ignoreCase = true) ||
                    cloud.method.equals("SEPA_INSTANT", ignoreCase = true)
                val createdMs = cloud.createdAt?.toDate()?.time ?: System.currentTimeMillis()
                repository.insertPayoutWire(
                    PayoutWireEntity(
                        referenceCode = payoutRef,
                        transactionType = if (isSimulated) "SIMULATED_BANK_WIRE" else "PROCESSED_PAYOUT",
                        method = cloud.method,
                        grossAmountUsd = grossUsd,
                        feeUsd = feeUsd,
                        netAmountUsd = netUsd,
                        convertedAmount = cloud.amount,
                        currencyCode = cloud.currency.ifBlank { "USD" },
                        exchangeRate = fxRate,
                        recipientName = cloud.recipientName,
                        bankName = when (cloud.method.uppercase()) {
                            "STRIPE_PAYOUT" -> "Stripe Connected Payout"
                            "PAYPAL" -> "PayPal Express"
                            else -> _payoutConfig.value.bankWire.bankName
                        },
                        ibanOrAccount = cloud.destinationSummary,
                        swiftBic = when (cloud.method.uppercase()) {
                            "STRIPE_PAYOUT" -> "STRIPE"
                            "PAYPAL" -> "PAYPAL"
                            else -> _payoutConfig.value.bankWire.swiftBic
                        },
                        country = _payoutConfig.value.bankWire.country,
                        clearingRail = when (cloud.method.uppercase()) {
                            "STRIPE_PAYOUT" -> "Stripe Live Payout"
                            "PAYPAL" -> "PayPal Instant"
                            "IDEAL", "SEPA_INSTANT" -> "iDEAL / SEPA Instant"
                            else -> "SEPA Target2 / SWIFT"
                        },
                        status = normalizedStatus,
                        isSimulatedWire = isSimulated,
                        timestamp = createdMs,
                        notes = "Synced in real time from Firestore ($normalizedStatus)"
                    )
                )
            }
        }
    }

    suspend fun exportPayoutHistoryAsCsv(processedOnly: Boolean = true): String {
        val records = if (processedOnly) {
            repository.processedPayouts.first()
        } else {
            repository.allPayoutWireHistory.first()
        }
        return PayoutHistoryExporter.generateFormattedText(
            records = records,
            format = PayoutExportFormat.CSV,
            scope = if (processedOnly) PayoutExportScope.PROCESSED_ONLY else PayoutExportScope.ALL_HISTORY
        )
    }

    suspend fun exportPayoutHistoryAsJson(processedOnly: Boolean = true): String {
        val records = if (processedOnly) {
            repository.processedPayouts.first()
        } else {
            repository.allPayoutWireHistory.first()
        }
        return PayoutHistoryExporter.generateFormattedText(
            records = records,
            format = PayoutExportFormat.JSON,
            scope = if (processedOnly) PayoutExportScope.PROCESSED_ONLY else PayoutExportScope.ALL_HISTORY
        )
    }

    // Currency Converter Feature State
    private val _converterTargetCurrency = MutableStateFlow(currencies[1]) // Default to EUR
    val converterTargetCurrency: StateFlow<CurrencyInfo> = _converterTargetCurrency.asStateFlow()

    private val _isScannedProductsListOpen = MutableStateFlow(false)
    val isScannedProductsListOpen: StateFlow<Boolean> = _isScannedProductsListOpen.asStateFlow()

    fun openScannedProductsList() {
        _isScannedProductsListOpen.value = true
    }

    fun closeScannedProductsList() {
        _isScannedProductsListOpen.value = false
    }

    fun setConverterTargetCurrency(currency: CurrencyInfo) {
        _converterTargetCurrency.value = currency
    }

    fun setConverterTargetCurrencyCode(code: String) {
        val found = currencies.find { it.code.equals(code, ignoreCase = true) }
        if (found != null) {
            _converterTargetCurrency.value = found
        }
    }

    /**
     * Converts an amount between any two currencies using current exchange rates.
     */
    fun convertCurrency(amount: Double, fromCurrencyCode: String, toCurrencyCode: String): Double {
        if (fromCurrencyCode.equals(toCurrencyCode, ignoreCase = true)) return amount
        val fromRate = liveRateMap.value[fromCurrencyCode.uppercase()]
            ?: ExchangeRateClient.baselineRates[fromCurrencyCode.uppercase()]
            ?: currencies.find { it.code.equals(fromCurrencyCode, ignoreCase = true) }?.exchangeRate
            ?: 1.0
        val toRate = liveRateMap.value[toCurrencyCode.uppercase()]
            ?: ExchangeRateClient.baselineRates[toCurrencyCode.uppercase()]
            ?: currencies.find { it.code.equals(toCurrencyCode, ignoreCase = true) }?.exchangeRate
            ?: 1.0

        if (fromRate <= 0.0) return amount
        val amountInUsd = amount / fromRate
        val result = amountInUsd * toRate
        return Math.round(result * 100.0) / 100.0
    }

    fun getEffectiveExchangeRate(fromCurrencyCode: String, toCurrencyCode: String): Double {
        if (fromCurrencyCode.equals(toCurrencyCode, ignoreCase = true)) return 1.0
        val fromRate = liveRateMap.value[fromCurrencyCode.uppercase()]
            ?: ExchangeRateClient.baselineRates[fromCurrencyCode.uppercase()]
            ?: currencies.find { it.code.equals(fromCurrencyCode, ignoreCase = true) }?.exchangeRate
            ?: 1.0
        val toRate = liveRateMap.value[toCurrencyCode.uppercase()]
            ?: ExchangeRateClient.baselineRates[toCurrencyCode.uppercase()]
            ?: currencies.find { it.code.equals(toCurrencyCode, ignoreCase = true) }?.exchangeRate
            ?: 1.0

        if (fromRate <= 0.0) return 1.0
        val rate = toRate / fromRate
        return Math.round(rate * 10000.0) / 10000.0
    }

    fun saveScannedProductToDb(
        name: String,
        price: Double,
        currency: String,
        barcode: String = "",
        barcodeFormat: String = "BARCODE",
        targetCurrency: String? = null,
        convertedPrice: Double? = null,
        notes: String? = null,
        onSuccess: (ScannedProductEntity) -> Unit = {}
    ) {
        val tgtCurrency = targetCurrency ?: _converterTargetCurrency.value.code
        val convPrice = convertedPrice ?: convertCurrency(price, currency, tgtCurrency)
        val rate = getEffectiveExchangeRate(currency, tgtCurrency)

        val product = ScannedProductEntity(
            name = name.ifBlank { "Scanned Product ($barcode)" },
            price = price,
            currency = currency,
            barcode = barcode,
            barcodeFormat = barcodeFormat,
            targetCurrency = tgtCurrency,
            convertedPrice = convPrice,
            exchangeRateUsed = rate,
            timestamp = System.currentTimeMillis(),
            category = if (barcode.startsWith("http")) "QR Web Link" else "Retail Product",
            notes = notes
        )
        viewModelScope.launch {
            val id = repository.insertScannedProduct(product)
            onSuccess(product.copy(id = id))
        }
    }

    fun deleteScannedProduct(product: ScannedProductEntity) {
        viewModelScope.launch {
            repository.deleteScannedProduct(product)
        }
    }

    fun deleteScannedProductById(id: Long) {
        viewModelScope.launch {
            repository.deleteScannedProductById(id)
        }
    }

    fun clearAllScannedProducts() {
        viewModelScope.launch {
            repository.clearAllScannedProducts()
        }
    }

    // Log filter & selection
    private val _logTypeFilter = MutableStateFlow(LogTypeFilter.ALL)
    val logTypeFilter: StateFlow<LogTypeFilter> = _logTypeFilter.asStateFlow()

    private val _selectedLog = MutableStateFlow<TransactionLogEntity?>(null)
    val selectedLog: StateFlow<TransactionLogEntity?> = _selectedLog.asStateFlow()

    fun setLogTypeFilter(filter: LogTypeFilter) {
        _logTypeFilter.value = filter
    }

    fun selectLog(log: TransactionLogEntity?) {
        _selectedLog.value = log
    }

    fun deleteLog(log: TransactionLogEntity) {
        viewModelScope.launch {
            repository.deleteLog(log)
            if (_selectedLog.value?.id == log.id) {
                _selectedLog.value = null
            }
        }
    }

    fun deleteLogById(id: Long) {
        viewModelScope.launch {
            repository.deleteLogById(id)
            if (_selectedLog.value?.id == id) {
                _selectedLog.value = null
            }
        }
    }

    fun logScannedItem(
        title: String,
        barcodeValue: String,
        barcodeFormat: String,
        amount: Double,
        currencyCode: String,
        customerName: String,
        country: String,
        notes: String? = null
    ) {
        val curr = currencies.find { it.code.equals(currencyCode, ignoreCase = true) } ?: _selectedCurrency.value
        val amountUsd = if (curr.exchangeRate > 0) amount / curr.exchangeRate else amount
        val log = TransactionLogEntity(
            logType = "SCANNED_ITEM",
            title = title.ifBlank { "Scanned Barcode: $barcodeValue" },
            barcodeOrRawValue = barcodeValue,
            barcodeFormat = barcodeFormat,
            amount = amount,
            currencyCode = curr.code,
            amountInUsd = amountUsd,
            customerOrRecipient = customerName.ifBlank { "Store Customer" },
            country = country.ifBlank { curr.defaultCountry },
            paymentMethod = "SCANNER",
            status = "COMPLETED",
            referenceCode = "SCAN-" + barcodeValue.takeLast(6).filter { it.isLetterOrDigit() }.ifEmpty { "101" } + "-${(100..999).random()}",
            notes = notes
        )
        viewModelScope.launch {
            repository.insertLog(log)
        }
    }

    fun logPayment(
        title: String,
        amount: Double,
        currencyCode: String,
        amountInUsd: Double,
        customerName: String,
        country: String,
        paymentMethod: String = "CARD",
        referenceCode: String = "PAY-${(1000..9999).random()}",
        status: String = "COMPLETED",
        notes: String? = null
    ) {
        val log = TransactionLogEntity(
            logType = "PAYMENT",
            title = title,
            barcodeOrRawValue = null,
            barcodeFormat = null,
            amount = amount,
            currencyCode = currencyCode,
            amountInUsd = amountInUsd,
            customerOrRecipient = customerName,
            country = country,
            paymentMethod = paymentMethod,
            status = status,
            referenceCode = referenceCode,
            notes = notes
        )
        viewModelScope.launch {
            repository.insertLog(log)
        }
    }

    // Transaction Summary State
    private val _currencyFilter = MutableStateFlow<String?>(null)
    val currencyFilter: StateFlow<String?> = _currencyFilter.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _sortOrder = MutableStateFlow(TransactionSortOrder.NEWEST)
    val sortOrder: StateFlow<TransactionSortOrder> = _sortOrder.asStateFlow()

    private val _selectedTransaction = MutableStateFlow<TransactionEntity?>(null)
    val selectedTransaction: StateFlow<TransactionEntity?> = _selectedTransaction.asStateFlow()

    fun setCurrencyFilter(currency: String?) {
        _currencyFilter.value = currency
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSortOrder(order: TransactionSortOrder) {
        _sortOrder.value = order
    }

    fun selectTransaction(transaction: TransactionEntity?) {
        _selectedTransaction.value = transaction
    }

    fun deleteTransaction(transaction: TransactionEntity) {
        viewModelScope.launch {
            repository.delete(transaction)
            if (_selectedTransaction.value?.id == transaction.id) {
                _selectedTransaction.value = null
            }
        }
    }

    fun deleteTransactionById(id: Int) {
        viewModelScope.launch {
            repository.deleteById(id)
            if (_selectedTransaction.value?.id == id) {
                _selectedTransaction.value = null
            }
        }
    }

    fun seedSampleTransactions() {
        val now = System.currentTimeMillis()
        val samples = listOf(
            TransactionEntity(
                amountInUsd = 49.99,
                targetCurrency = "EUR",
                convertedAmount = 45.99,
                customerName = "Sophie Dubois",
                country = "France",
                timestamp = now - 1000L * 60 * 18,
                stripeSubscriptionId = "sub_live_eu948201"
            ),
            TransactionEntity(
                amountInUsd = 120.00,
                targetCurrency = "GBP",
                convertedAmount = 93.60,
                customerName = "Liam O'Connor",
                country = "United Kingdom",
                timestamp = now - 1000L * 60 * 65,
                stripeSubscriptionId = "sub_live_uk772190"
            ),
            TransactionEntity(
                amountInUsd = 150.00,
                targetCurrency = "JPY",
                convertedAmount = 23280.00,
                customerName = "Kenji Takahashi",
                country = "Japan",
                timestamp = now - 1000L * 60 * 60 * 3,
                stripeSubscriptionId = "sub_live_jp519823"
            ),
            TransactionEntity(
                amountInUsd = 65.00,
                targetCurrency = "CNY",
                convertedAmount = 471.25,
                customerName = "Wei Zhang",
                country = "China",
                timestamp = now - 1000L * 60 * 60 * 5,
                stripeSubscriptionId = "sub_live_cn339182"
            ),
            TransactionEntity(
                amountInUsd = 199.99,
                targetCurrency = "USD",
                convertedAmount = 199.99,
                customerName = "Michael Chang",
                country = "United States",
                timestamp = now - 1000L * 60 * 60 * 12,
                stripeSubscriptionId = "sub_live_us882194"
            ),
            TransactionEntity(
                amountInUsd = 89.50,
                targetCurrency = "EUR",
                convertedAmount = 82.34,
                customerName = "Elena Rostova",
                country = "Germany",
                timestamp = now - 1000L * 60 * 60 * 26,
                stripeSubscriptionId = "sub_live_de661902"
            ),
            TransactionEntity(
                amountInUsd = 250.00,
                targetCurrency = "JPY",
                convertedAmount = 38800.00,
                customerName = "Hiroshi Tanaka",
                country = "Japan",
                timestamp = now - 1000L * 60 * 60 * 38,
                stripeSubscriptionId = "sub_live_jp110948"
            ),
            TransactionEntity(
                amountInUsd = 75.00,
                targetCurrency = "GBP",
                convertedAmount = 58.50,
                customerName = "Olivia Smith",
                country = "Australia",
                timestamp = now - 1000L * 60 * 60 * 52,
                stripeSubscriptionId = "sub_live_au440182"
            )
        )

        val sampleLogs = listOf(
            TransactionLogEntity(
                logType = "SCANNED_ITEM",
                title = "Glaba Pro Storefront Package",
                barcodeOrRawValue = "https://glaba.pro/pay?m=org_6RsNhnGbSQ3s7rFPAoYfQjA&c=EUR&code=GLOBAL15",
                barcodeFormat = "QR_CODE",
                amount = 45.99,
                currencyCode = "EUR",
                amountInUsd = 49.99,
                customerOrRecipient = "Sophie Dubois",
                country = "France",
                paymentMethod = "SCANNER",
                status = "COMPLETED",
                timestamp = now - 1000L * 60 * 18,
                referenceCode = "SCAN-QR-9482",
                notes = "Glaba Storefront QR link scan"
            ),
            TransactionLogEntity(
                logType = "PAYMENT",
                title = "POS Retail Card Checkout",
                barcodeOrRawValue = null,
                barcodeFormat = null,
                amount = 93.60,
                currencyCode = "GBP",
                amountInUsd = 120.00,
                customerOrRecipient = "Liam O'Connor",
                country = "United Kingdom",
                paymentMethod = "CARD",
                status = "COMPLETED",
                timestamp = now - 1000L * 60 * 65,
                referenceCode = "POS-UK-7721",
                notes = "Contactless Visa card terminal"
            ),
            TransactionLogEntity(
                logType = "SCANNED_ITEM",
                title = "Tokyo Electronics Pack (UPC-A)",
                barcodeOrRawValue = "012345678905",
                barcodeFormat = "UPC_A",
                amount = 23280.00,
                currencyCode = "JPY",
                amountInUsd = 150.00,
                customerOrRecipient = "Kenji Takahashi",
                country = "Japan",
                paymentMethod = "SCANNER",
                status = "COMPLETED",
                timestamp = now - 1000L * 60 * 60 * 3,
                referenceCode = "SCAN-UPC-5198",
                notes = "Inventory barcode check-in"
            ),
            TransactionLogEntity(
                logType = "PAYMENT",
                title = "SEPA Instant Bank Transfer",
                barcodeOrRawValue = null,
                barcodeFormat = null,
                amount = 82.34,
                currencyCode = "EUR",
                amountInUsd = 89.50,
                customerOrRecipient = "Elena Rostova",
                country = "Germany",
                paymentMethod = "SEPA",
                status = "COMPLETED",
                timestamp = now - 1000L * 60 * 60 * 26,
                referenceCode = "SEPA-DE-6619",
                notes = "Direct European SEPA payment"
            ),
            TransactionLogEntity(
                logType = "SCANNED_ITEM",
                title = "Shanghai Logistics Code 128",
                barcodeOrRawValue = "CN-SH-99210",
                barcodeFormat = "CODE_128",
                amount = 471.25,
                currencyCode = "CNY",
                amountInUsd = 65.00,
                customerOrRecipient = "Wei Zhang",
                country = "China",
                paymentMethod = "SCANNER",
                status = "COMPLETED",
                timestamp = now - 1000L * 60 * 60 * 5,
                referenceCode = "SCAN-C128-3391",
                notes = "Warehouse handheld barcode dispatch"
            ),
            TransactionLogEntity(
                logType = "PAYMENT",
                title = "Apple Pay Express Checkout",
                barcodeOrRawValue = null,
                barcodeFormat = null,
                amount = 199.99,
                currencyCode = "USD",
                amountInUsd = 199.99,
                customerOrRecipient = "Michael Chang",
                country = "United States",
                paymentMethod = "APPLE_GOOGLE_PAY",
                status = "COMPLETED",
                timestamp = now - 1000L * 60 * 60 * 12,
                referenceCode = "PAY-US-8821",
                notes = "NFC Biometric Apple Pay authorization"
            )
        )

        val sampleTerminalLogs = listOf(
            TerminalTransactionLogEntity(
                terminalId = "POS-TERM-01",
                transactionType = "SALE",
                productName = "Glaba NFC Smart Terminal Pro",
                productSku = "GLB-NFC-PRO",
                quantity = 3,
                unitPrice = 149.00,
                totalAmount = 447.00,
                currencyCode = "EUR",
                amountInUsd = 485.00,
                paymentMethod = "CARD",
                paymentRail = "SEPA Instant",
                customerName = "Sophie Dubois",
                status = "COMPLETED",
                referenceCode = "TERM-PRO-101",
                timestamp = now - 1000L * 60 * 40
            ),
            TerminalTransactionLogEntity(
                terminalId = "POS-TERM-01",
                transactionType = "SALE",
                productName = "SEPA Euro QR Countertop Stand",
                productSku = "GLB-QR-EUR",
                quantity = 5,
                unitPrice = 49.00,
                totalAmount = 245.00,
                currencyCode = "EUR",
                amountInUsd = 266.00,
                paymentMethod = "QR_CODE",
                paymentRail = "iDEAL / SEPA",
                customerName = "Elena Rostova",
                status = "COMPLETED",
                referenceCode = "TERM-QR-102",
                timestamp = now - 1000L * 60 * 60 * 22
            ),
            TerminalTransactionLogEntity(
                terminalId = "POS-TERM-02",
                transactionType = "SALE",
                productName = "GlobalMarket RFID Card Reader",
                productSku = "GLB-RFID-02",
                quantity = 2,
                unitPrice = 110.00,
                totalAmount = 220.00,
                currencyCode = "GBP",
                amountInUsd = 220.00,
                paymentMethod = "NFC",
                paymentRail = "Faster Payments",
                customerName = "Liam O'Connor",
                status = "COMPLETED",
                referenceCode = "TERM-RFID-103",
                timestamp = now - 1000L * 60 * 60 * 48
            ),
            TerminalTransactionLogEntity(
                terminalId = "POS-TERM-01",
                transactionType = "SALE",
                productName = "Biometric Security Keychain",
                productSku = "GLB-BIO-KEY",
                quantity = 4,
                unitPrice = 39.00,
                totalAmount = 156.00,
                currencyCode = "USD",
                amountInUsd = 156.00,
                paymentMethod = "CARD",
                paymentRail = "FedNow",
                customerName = "Michael Chang",
                status = "COMPLETED",
                referenceCode = "TERM-BIO-104",
                timestamp = now - 1000L * 60 * 60 * 72
            )
        )

        val samplePosSales = listOf(
            SalesTransactionEntity(
                transactionReference = "POS-SAMPLE-${now % 100000}-A",
                timestamp = now - 1000L * 60 * 40,
                customerName = "Sophie Dubois",
                subtotalAmount = 447.00,
                totalAmount = 447.00,
                currency = "EUR",
                amountInUsd = 485.00,
                exchangeRate = 0.92,
                paymentMethod = "CARD",
                paymentStatus = "COMPLETED",
                terminalId = "POS-TERM-01",
                itemCount = 3,
                itemsSummary = "3x Glaba NFC Smart Terminal Pro",
                receiptNumber = "RCPT-101"
            ),
            SalesTransactionEntity(
                transactionReference = "POS-SAMPLE-${now % 100000}-B",
                timestamp = now - 1000L * 60 * 60 * 22,
                customerName = "Elena Rostova",
                subtotalAmount = 245.00,
                totalAmount = 245.00,
                currency = "EUR",
                amountInUsd = 266.00,
                exchangeRate = 0.92,
                paymentMethod = "QR_CODE",
                paymentStatus = "COMPLETED",
                terminalId = "POS-TERM-01",
                itemCount = 5,
                itemsSummary = "5x SEPA Euro QR Countertop Stand",
                receiptNumber = "RCPT-102"
            )
        )

        viewModelScope.launch {
            repository.insertAll(samples)
            repository.insertLogs(sampleLogs)
            repository.insertTerminalLogs(sampleTerminalLogs)
            repository.insertSalesTransactions(samplePosSales)
        }
    }

    fun translate(key: String): String {
        return translations[_selectedLanguage.value]?.get(key) ?: key
    }

    fun selectLanguage(language: AppLanguage) {
        _selectedLanguage.value = language
    }

    fun selectTab(tab: Int) {
        _selectedTab.value = tab
    }

    fun selectCurrency(currency: CurrencyInfo) {
        val currentLiveRate = _liveRateMap.value[currency.code] ?: currency.exchangeRate
        val currentLiveChange = _rateChangePercents.value[currency.code] ?: currency.liveChangePercent
        val updatedCurrency = currency.copy(
            exchangeRate = currentLiveRate,
            liveChangePercent = currentLiveChange
        )
        _selectedCurrency.value = updatedCurrency
        selectedCountry.value = currency.defaultCountry
        _simulatorBillingCountry.value = currency.defaultCountry
        if (_simulatorDisplayCurrencyCode.value != "USD") {
            _simulatorDisplayCurrencyCode.value = updatedCurrency.code
        }
        val rails = getPaymentRailsForCurrency(currency.code)
        _selectedPaymentRail.value = rails.firstOrNull()
        analyticsLogger.logCurrencySelected(
            currencyCode = updatedCurrency.code,
            region = updatedCurrency.region,
            exchangeRate = currentLiveRate
        )
    }

    fun selectSimulatorCurrency(currency: Currency) {
        selectCurrency(findAnyCurrencyInfo(currency.code))
    }

    fun selectPaymentRail(rail: LocalPaymentRail) {
        _selectedPaymentRail.value = rail
        analyticsLogger.logPaymentRailSelected(
            currencyCode = _selectedCurrency.value.code,
            railId = rail.id,
            railName = rail.name,
            isInstant = rail.isInstant
        )
    }

    // =====================================================
    // TRANSACTION SIMULATOR BIOMETRIC + JETPACK CREDENTIALS GATE
    // =====================================================
    private val _simulatorSecurityState = MutableStateFlow(SimulatorSecurityState())
    val simulatorSecurityState: StateFlow<SimulatorSecurityState> = _simulatorSecurityState.asStateFlow()

    fun inspectSimulatorBiometricCapability(context: Context): BiometricCapabilityReport {
        return simulatorSecurityGateway.inspectCapability(context)
    }

    fun applyBiometricCapability(report: BiometricCapabilityReport) {
        _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
            capabilitySummary = report.summaryLabel,
            hardwareStatus = report.status,
            supportsStrongBiometric = report.supportsStrongBiometric,
            needsEnrollment = report.status == BiometricHardwareStatus.NONE_ENROLLED
        )
    }

    fun applyBiometricCapabilityAndArmLock(report: BiometricCapabilityReport? = null) {
        if (report != null) {
            applyBiometricCapability(report)
        }
        val current = _simulatorSecurityState.value
        if (current.isBiometricGuardEnabled && current.lastUnlockedAtMs == null) {
            _simulatorSecurityState.value = current.copy(
                isLocked = true,
                errorMessage = null
            )
        }
    }

    fun refreshSimulatorBiometricCapability(context: Context) {
        val report = inspectSimulatorBiometricCapability(context)
        applyBiometricCapability(report)
    }

    fun armSimulatorBiometricLock(context: Context? = null) {
        val report = context?.let { inspectSimulatorBiometricCapability(it) }
        applyBiometricCapabilityAndArmLock(report)
    }

    fun lockSimulatorNow() {
        _isSimulatorModalOpen.value = false
        _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
            isLocked = true,
            isAuthenticating = false,
            errorMessage = null
        )
        analyticsLogger.logEvent("simulator_locked_manually")
    }

    fun setSimulatorBiometricGuardEnabled(enabled: Boolean, context: Context? = null) {
        if (context != null) {
            refreshSimulatorBiometricCapability(context)
        }
        _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
            isBiometricGuardEnabled = enabled,
            isLocked = enabled,
            errorMessage = null
        )
        if (!enabled) {
            _isSimulatorModalOpen.value = false
        }
        analyticsLogger.logEvent(
            "simulator_biometric_guard_toggled",
            mapOf("enabled" to if (enabled) 1L else 0L)
        )
    }

    fun createSimulatorBiometricEnrollIntent(): Intent {
        return simulatorSecurityGateway.createBiometricEnrollIntent()
    }

    fun unlockSimulatorWithBiometrics(context: Context) {
        refreshSimulatorBiometricCapability(context)
        _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
            isAuthenticating = true,
            errorMessage = null
        )
        simulatorSecurityGateway.authenticateBiometric(context) { result ->
            when (result) {
                is SimulatorAuthResult.Verified -> {
                    _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
                        isLocked = false,
                        isAuthenticating = false,
                        needsEnrollment = false,
                        lastUnlockMethod = result.methodLabel,
                        lastCredentialType = result.credentialType,
                        lastUnlockedAtMs = result.timestampMs,
                        errorMessage = null
                    )
                    analyticsLogger.logEvent(
                        "simulator_biometric_unlocked",
                        mapOf("method" to result.methodLabel)
                    )
                }

                is SimulatorAuthResult.EnrollmentRequired -> {
                    _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
                        isAuthenticating = false,
                        needsEnrollment = true,
                        errorMessage = result.message
                    )
                }

                SimulatorAuthResult.Cancelled -> {
                    _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
                        isAuthenticating = false,
                        errorMessage = "Biometric prompt dismissed. Authenticate to access the Transaction Simulator."
                    )
                }

                is SimulatorAuthResult.Failed -> {
                    _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
                        isAuthenticating = false,
                        errorMessage = result.message
                    )
                }
            }
        }
    }

    fun unlockSimulatorWithJetpackCredentials(context: Context) {
        refreshSimulatorBiometricCapability(context)
        viewModelScope.launch {
            _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
                isAuthenticating = true,
                errorMessage = null
            )
            when (val result = simulatorSecurityGateway.authenticateWithJetpackCredentials(context)) {
                is SimulatorAuthResult.Verified -> {
                    _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
                        isLocked = false,
                        isAuthenticating = false,
                        needsEnrollment = false,
                        lastUnlockMethod = result.methodLabel,
                        lastCredentialType = result.credentialType,
                        lastUnlockedAtMs = result.timestampMs,
                        errorMessage = null
                    )
                    analyticsLogger.logEvent(
                        "simulator_credentials_unlocked",
                        mapOf("credential_type" to result.credentialType)
                    )
                }

                is SimulatorAuthResult.EnrollmentRequired -> {
                    _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
                        isAuthenticating = false,
                        needsEnrollment = true,
                        errorMessage = result.message
                    )
                }

                SimulatorAuthResult.Cancelled -> {
                    _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
                        isAuthenticating = false,
                        errorMessage = "Jetpack Credentials check cancelled."
                    )
                }

                is SimulatorAuthResult.Failed -> {
                    _simulatorSecurityState.value = _simulatorSecurityState.value.copy(
                        isAuthenticating = false,
                        errorMessage = result.message
                    )
                }
            }
        }
    }

    fun openSimulatorModal() {
        val security = _simulatorSecurityState.value
        if (security.isBiometricGuardEnabled && security.isLocked) {
            _simulatorSecurityState.value = security.copy(
                errorMessage = "Verify with Biometrics or Jetpack Credentials to unlock the Transaction Simulator."
            )
            return
        }
        _isSimulatorModalOpen.value = true
        val curr = _selectedCurrency.value
        val activeRail = _selectedPaymentRail.value ?: getPaymentRailsForCurrency(curr.code).firstOrNull()
        val amount = _amountUsd.value.toDoubleOrNull() ?: 49.99
        analyticsLogger.logSimulatorModalOpened(
            currencyCode = curr.code,
            railId = activeRail?.id ?: "default",
            amountUsd = amount,
            cartItemCount = _terminalCartItems.value.sumOf { it.quantity }
        )
    }

    fun closeSimulatorModal() {
        _isSimulatorModalOpen.value = false
    }

    fun updateSimulatorCustomerName(name: String) {
        _simulatorCustomerName.value = name
    }

    fun updateSimulatorBillingCountry(country: String) {
        _simulatorBillingCountry.value = country
    }

    fun getPaymentRailsForCurrency(currencyCode: String): List<LocalPaymentRail> {
        return when (currencyCode.uppercase()) {
            "EUR" -> listOf(
                LocalPaymentRail("sepa_instant", "SEPA Instant", "0.20%", "< 10 sec", "European Instant Credit Transfer", true),
                LocalPaymentRail("ideal", "iDEAL", "€0.29 flat", "Real-time", "Netherlands Direct Bank Authorization", true),
                LocalPaymentRail("bancontact", "Bancontact", "0.85%", "Real-time", "Belgium Leading Debit Rail", true),
                LocalPaymentRail("sofort", "Sofort / Klarna", "1.40%", "Real-time", "DACH Region Instant Pay", true),
                LocalPaymentRail("bank_wire_eur", "Bank Wire / SWIFT", "€12.00 flat fee", "1-2 days", "Direct Interbank Wire Transfer", false),
                LocalPaymentRail("paypal_eur", "PayPal Europe", "2.90% + €0.35", "Instant", "PayPal Digital Wallet & Instant Payout", true)
            )
            "GBP" -> listOf(
                LocalPaymentRail("faster_payments", "Faster Payments", "£0.20 flat", "Instant", "UK Bank Real-Time Rail", true),
                LocalPaymentRail("bacs", "BACS Direct Debit", "0.50%", "1-3 days", "UK Standard Direct Debit", false),
                LocalPaymentRail("open_banking_uk", "Open Banking UK", "0.35%", "Instant", "Authorized Push Payment (APP)", true),
                LocalPaymentRail("bank_wire_gbp", "CHAPS / Bank Wire", "£10.00 flat fee", "Same Day", "High-value UK Bank Wire Settlement", true),
                LocalPaymentRail("paypal_gbp", "PayPal UK", "2.90% + £0.30", "Instant", "PayPal Digital Wallet & Instant Payout", true)
            )
            "JPY" -> listOf(
                LocalPaymentRail("konbini", "Konbini Convenience", "1.50%", "Real-time", "Lawson, 7-Eleven & FamilyMart cash voucher", true),
                LocalPaymentRail("paypay", "PayPay / LINE Pay", "1.98%", "Instant", "Japan Mobile QR Payment", true),
                LocalPaymentRail("jcb", "JCB Debit / Credit", "2.10%", "Instant", "Domestic Japan Card Network", true)
            )
            "CNY" -> listOf(
                LocalPaymentRail("alipay", "Alipay Global", "1.20%", "Instant", "Cross-Border Escrow & QR", true),
                LocalPaymentRail("wechat", "WeChat Pay", "1.20%", "Instant", "Tencent Tenpay Real-Time Rail", true),
                LocalPaymentRail("unionpay", "China UnionPay", "1.10%", "Instant", "Domestic Interbank Bankcard Rail", true)
            )
            "CAD" -> listOf(
                LocalPaymentRail("interac", "Interac e-Transfer", "CA$0.50 flat", "Instant", "Canadian Interbank Real-Time Debit", true),
                LocalPaymentRail("eft_ca", "Canada Pre-Auth Debit", "0.60%", "1-2 days", "Canadian Direct Bank Debit", false)
            )
            "AUD" -> listOf(
                LocalPaymentRail("payid", "PayID / Osko", "A$0.25 flat", "Instant", "New Payments Platform (NPP) Australia", true),
                LocalPaymentRail("bpay", "BPAY", "0.75%", "Next Day", "Australian Bill Payment System", false)
            )
            "CHF" -> listOf(
                LocalPaymentRail("twint", "TWINT", "1.30%", "Instant", "Swiss Mobile Payment App", true),
                LocalPaymentRail("postfinance", "PostFinance Pay", "0.90%", "Real-time", "Swiss Post Direct Debit", true)
            )
            "SGD" -> listOf(
                LocalPaymentRail("paynow", "PayNow", "0.30%", "Instant", "Singapore FAST Real-Time Network", true),
                LocalPaymentRail("grabpay", "GrabPay Singapore", "1.80%", "Instant", "Southeast Asia Mobile Wallet", true)
            )
            "INR" -> listOf(
                LocalPaymentRail("upi", "UPI Instant", "0.00% Zero-Fee", "Instant", "NPCI Unified Payments Interface", true),
                LocalPaymentRail("rupay", "RuPay Debit", "0.40%", "Instant", "Indian National Card Rail", true),
                LocalPaymentRail("netbanking", "NetBanking", "1.20%", "Real-time", "50+ Indian Bank Gateways", true)
            )
            "BRL" -> listOf(
                LocalPaymentRail("pix", "Pix Instant", "0.20%", "Instant 24/7", "Central Bank of Brazil Real-Time Network", true),
                LocalPaymentRail("boleto", "Boleto Bancário", "R$2.50 flat", "1-2 days", "Brazilian Cash Voucher / Barcode Slip", false)
            )
            "MXN" -> listOf(
                LocalPaymentRail("spei", "SPEI Instant", "Mex$5.00 flat", "Instant", "Banco de México Real-Time Interbank", true),
                LocalPaymentRail("oxxo", "OXXO Pay", "3.00%", "Cash Voucher", "Convenience Store Barcode Voucher", false)
            )
            else -> listOf(
                LocalPaymentRail("fednow", "FedNow / RTP Instant", "0.15%", "Instant 24/7", "US Real-Time Gross Settlement", true),
                LocalPaymentRail("ach", "ACH Bank Debit", "$0.25 flat", "1-2 days", "Automated Clearing House US", false),
                LocalPaymentRail("bank_wire", "Bank Wire Transfer", "$15.00 flat fee", "1-2 days", "SWIFT / Interbank Wire Transfer", false),
                LocalPaymentRail("paypal", "PayPal Global", "2.90% + $0.30", "Instant", "PayPal Digital Wallet & Instant Payout", true),
                LocalPaymentRail("cards", "Visa / Mastercard Local", "1.50%", "Instant", "US Domestic Card Interchange", true)
            )
        }
    }

    fun refreshExchangeRates(baseCurrency: String = "USD") {
        viewModelScope.launch {
            _isRateRefreshing.value = true
            try {
                // Attempt public ExchangeRate API call with graceful offline cross-rate fallback
                val (fetchedRates, isOnline) = exchangeRateFetcher(baseCurrency)
                _fxApiIsLive.value = isOnline

                val newRateMap = _liveRateMap.value.toMutableMap()
                val newChangeMap = _rateChangePercents.value.toMutableMap()
                val now = System.currentTimeMillis()
                val baselineMap = com.example.data.ExchangeRateClient.calculateBaselineRatesForBase(baseCurrency)
                val baseToUsd = com.example.data.ExchangeRateClient.baselineRates[baseCurrency] ?: 1.0

                val allCurrencyDefaults = buildMap {
                    supportedStripeCurrencies.forEach { put(it.code, it.exchangeRate) }
                    currencies.forEach { put(it.code, it.exchangeRate) }
                }

                allCurrencyDefaults.forEach { (code, defaultUsdRate) ->
                    val apiRate = fetchedRates[code]
                    val effectiveRate = if (apiRate != null && apiRate > 0.0) {
                        apiRate
                    } else {
                        val baseline = baselineMap[code] ?: (defaultUsdRate / baseToUsd)
                        baseline
                    }
                    val roundedRate = Math.round(effectiveRate * 10000.0) / 10000.0
                    newRateMap[code] = roundedRate

                    val baseAnchor = com.example.data.ExchangeRateClient.baselineRates[code] ?: defaultUsdRate
                    val changePct = if (baseAnchor > 0.0) {
                        Math.round(((roundedRate - baseAnchor) / baseAnchor) * 10000.0) / 100.0
                    } else {
                        0.0
                    }
                    newChangeMap[code] = changePct
                }

                _liveRateMap.value = newRateMap
                _rateChangePercents.value = newChangeMap
                _lastRateRefreshTimestamp.value = now

                // Update selected currency with live rate
                val currentSelected = _selectedCurrency.value
                val updatedRate = newRateMap[currentSelected.code] ?: currentSelected.exchangeRate
                val updatedChange = newChangeMap[currentSelected.code] ?: currentSelected.liveChangePercent
                _selectedCurrency.value = currentSelected.copy(
                    exchangeRate = updatedRate,
                    liveChangePercent = updatedChange
                )
                analyticsLogger.logFxRatesRefreshed(
                    baseCurrency = baseCurrency,
                    isOnline = isOnline
                )
            } finally {
                delay(150)
                _isRateRefreshing.value = false
            }
        }
    }

    fun calculateConvertedAmount(amountUsd: Double, targetCurrency: CurrencyInfo): Double {
        val rate = _liveRateMap.value[targetCurrency.code] ?: targetCurrency.exchangeRate
        return amountUsd * rate
    }

    fun calculateInverseRate(targetCurrency: CurrencyInfo): Double {
        val rate = _liveRateMap.value[targetCurrency.code] ?: targetCurrency.exchangeRate
        return if (rate > 0.0) 1.0 / rate else 1.0
    }

    fun calculateFxSavingsUsd(amountUsd: Double): Double {
        return Math.round(amountUsd * 0.035 * 100.0) / 100.0
    }

    fun simulatePaymentWithDetails(
        amountUsd: Double,
        targetCurrency: CurrencyInfo,
        paymentRail: LocalPaymentRail,
        customerName: String,
        country: String,
        onSuccess: (TransactionEntity) -> Unit = {}
    ) {
        val cartSnapshot = _terminalCartItems.value
        val skuSummary = buildCartSummarySuffix(cartSnapshot)
        val rate = _liveRateMap.value[targetCurrency.code] ?: targetCurrency.exchangeRate
        val converted = amountUsd * rate
        val refCode = "SIM-${paymentRail.id.take(4).uppercase()}-${(10000..99999).random()}"
        val nowMs = System.currentTimeMillis()
        val resolvedCustomer = customerName.ifBlank { "Localized Simulator Customer" }
        val resolvedCountry = country.ifBlank { targetCurrency.defaultCountry }
        val transaction = TransactionEntity(
            amountInUsd = amountUsd,
            targetCurrency = targetCurrency.code,
            convertedAmount = converted,
            customerName = resolvedCustomer,
            country = resolvedCountry,
            timestamp = nowMs,
            stripeSubscriptionId = "sim_${targetCurrency.code.lowercase()}_${refCode}"
        )
        val skuNotes = if (skuSummary.isNotBlank()) " | SKUs: $skuSummary" else ""
        val logEntity = TransactionLogEntity(
            logType = "PAYMENT",
            title = if (skuSummary.isNotBlank()) {
                "Terminal Sale (${cartSnapshot.sumOf { it.quantity }} items • ${targetCurrency.code})"
            } else {
                "Simulated ${paymentRail.name} Payment (${targetCurrency.code})"
            },
            barcodeOrRawValue = if (skuSummary.isNotBlank()) "SKU:$skuSummary:$refCode" else "SIM:${targetCurrency.code}:$converted:$refCode",
            barcodeFormat = if (skuSummary.isNotBlank()) "QR_SKU_CART" else "SIMULATOR",
            amount = converted,
            currencyCode = targetCurrency.code,
            amountInUsd = amountUsd,
            customerOrRecipient = resolvedCustomer,
            country = resolvedCountry,
            paymentMethod = paymentRail.id,
            status = "SETTLED",
            referenceCode = refCode,
            notes = "Live FX rate 1 USD = $rate ${targetCurrency.code} via ${paymentRail.name} (${paymentRail.settlementTime})$skuNotes"
        )
        val simulatedPayment = SimulatedPaymentEntity(
            referenceCode = refCode,
            amountUsd = amountUsd,
            convertedAmount = converted,
            targetCurrency = targetCurrency.code,
            exchangeRate = rate,
            paymentRailId = paymentRail.id,
            paymentRailName = paymentRail.name,
            feeText = paymentRail.feeText,
            customerName = resolvedCustomer,
            country = resolvedCountry,
            status = "SETTLED",
            timestampMs = nowMs
        )

        analyticsLogger.logPaymentSimulated(
            currencyCode = targetCurrency.code,
            railId = paymentRail.id,
            amountUsd = amountUsd,
            localizedAmount = converted,
            cartItemCount = cartSnapshot.sumOf { it.quantity },
            referenceCode = refCode
        )

        onSuccess(transaction)
        viewModelScope.launch {
            repository.insert(transaction)
            repository.insertLog(logEntity)
            repository.insertSimulatedPayment(simulatedPayment)
            if (cartSnapshot.isNotEmpty()) {
                repository.insertSalesTransaction(
                    SalesTransactionEntity(
                        transactionReference = refCode,
                        customerName = customerName.ifBlank { "Walk-in Customer" },
                        subtotalAmount = converted,
                        totalAmount = converted,
                        currency = targetCurrency.code,
                        amountInUsd = amountUsd,
                        exchangeRate = rate,
                        paymentMethod = paymentRail.name,
                        paymentStatus = "COMPLETED",
                        terminalId = "POS-TERM-01",
                        cashierName = _userProfile.value.name,
                        itemCount = cartSnapshot.sumOf { it.quantity },
                        itemsSummary = skuSummary,
                        receiptNumber = refCode,
                        notes = "Settled scanned SKU cart via ${paymentRail.name}"
                    )
                )
                commitTerminalCartSettlement(cartSnapshot)
            }
        }
    }

    suspend fun saveSimulatedPayment(
        amountUsd: Double,
        targetCurrency: CurrencyInfo,
        paymentRail: LocalPaymentRail,
        customerName: String,
        country: String
    ): TransactionEntity {
        val cartSnapshot = _terminalCartItems.value
        val skuSummary = buildCartSummarySuffix(cartSnapshot)
        val rate = _liveRateMap.value[targetCurrency.code] ?: targetCurrency.exchangeRate
        val converted = amountUsd * rate
        val refCode = "SIM-${paymentRail.id.take(4).uppercase()}-${(10000..99999).random()}"
        val nowMs = System.currentTimeMillis()
        val resolvedCustomer = customerName.ifBlank { "Localized Simulator Customer" }
        val resolvedCountry = country.ifBlank { targetCurrency.defaultCountry }
        val transaction = TransactionEntity(
            amountInUsd = amountUsd,
            targetCurrency = targetCurrency.code,
            convertedAmount = converted,
            customerName = resolvedCustomer,
            country = resolvedCountry,
            timestamp = nowMs,
            stripeSubscriptionId = "sim_${targetCurrency.code.lowercase()}_${refCode}"
        )
        val skuNotes = if (skuSummary.isNotBlank()) " | SKUs: $skuSummary" else ""
        val logEntity = TransactionLogEntity(
            logType = "PAYMENT",
            title = if (skuSummary.isNotBlank()) {
                "Terminal Sale (${cartSnapshot.sumOf { it.quantity }} items • ${targetCurrency.code})"
            } else {
                "Simulated ${paymentRail.name} Payment (${targetCurrency.code})"
            },
            barcodeOrRawValue = if (skuSummary.isNotBlank()) "SKU:$skuSummary:$refCode" else "SIM:${targetCurrency.code}:$converted:$refCode",
            barcodeFormat = if (skuSummary.isNotBlank()) "QR_SKU_CART" else "SIMULATOR",
            amount = converted,
            currencyCode = targetCurrency.code,
            amountInUsd = amountUsd,
            customerOrRecipient = resolvedCustomer,
            country = resolvedCountry,
            paymentMethod = paymentRail.id,
            status = "SETTLED",
            referenceCode = refCode,
            notes = "Live FX rate 1 USD = $rate ${targetCurrency.code} via ${paymentRail.name}$skuNotes"
        )
        val simulatedPayment = SimulatedPaymentEntity(
            referenceCode = refCode,
            amountUsd = amountUsd,
            convertedAmount = converted,
            targetCurrency = targetCurrency.code,
            exchangeRate = rate,
            paymentRailId = paymentRail.id,
            paymentRailName = paymentRail.name,
            feeText = paymentRail.feeText,
            customerName = resolvedCustomer,
            country = resolvedCountry,
            status = "SETTLED",
            timestampMs = nowMs
        )
        repository.insert(transaction)
        repository.insertLog(logEntity)
        repository.insertSimulatedPayment(simulatedPayment)
        commitTerminalCartSettlement(cartSnapshot)
        analyticsLogger.logPaymentSimulated(
            currencyCode = targetCurrency.code,
            railId = paymentRail.id,
            amountUsd = amountUsd,
            localizedAmount = converted,
            cartItemCount = cartSnapshot.sumOf { it.quantity },
            referenceCode = refCode
        )
        return transaction
    }

    fun deleteSimulatedPayment(id: Long) {
        viewModelScope.launch {
            repository.deleteSimulatedPaymentById(id)
        }
    }

    fun clearSimulatedPayments() {
        viewModelScope.launch {
            repository.clearAllSimulatedPayments()
        }
    }

    fun updateAmountUsd(amount: String, source: String = "manual_input") {
        // Allow only valid numeric inputs
        if (amount.isEmpty() || amount.toDoubleOrNull() != null || amount.endsWith(".")) {
            _amountUsd.value = amount
            val parsed = amount.toDoubleOrNull()
            if (parsed != null && parsed > 0.0 && source != "manual_input") {
                analyticsLogger.logAmountUpdated(parsed, source)
            }
        }
    }

    fun trackTerminalScreenViewed(screenName: String = "sales_terminal_simulator") {
        analyticsLogger.logTerminalScreenViewed(
            screenName = screenName,
            currencyCode = _selectedCurrency.value.code
        )
    }

    fun trackFeeBreakdownToggled(expanded: Boolean) {
        val curr = _selectedCurrency.value
        val rail = _selectedPaymentRail.value ?: getPaymentRailsForCurrency(curr.code).firstOrNull()
        analyticsLogger.logFeeBreakdownToggled(
            expanded = expanded,
            currencyCode = curr.code,
            railId = rail?.id ?: "default"
        )
    }

    fun trackCurrencyFilterChanged(regionFilter: String, hasSearchQuery: Boolean) {
        analyticsLogger.logCurrencyFilterChanged(
            regionFilter = regionFilter,
            hasSearchQuery = hasSearchQuery
        )
    }

    fun trackPayoutBannerOpened() {
        analyticsLogger.logPayoutModalOpened(_selectedCurrency.value.code)
    }

    private val _stripeTerminalCheckoutState =
        MutableStateFlow<StripeTerminalCheckoutState>(StripeTerminalCheckoutState.Idle)
    val stripeTerminalCheckoutState: StateFlow<StripeTerminalCheckoutState> =
        _stripeTerminalCheckoutState.asStateFlow()

    val simulatedCheckoutCustomers: List<SimulatedCheckoutCustomer> =
        StripePaymentSheetConfigFactory.defaultCustomers

    private val _selectedSimulatedCustomer =
        MutableStateFlow(StripePaymentSheetConfigFactory.defaultCustomers.first())
    val selectedSimulatedCustomer: StateFlow<SimulatedCheckoutCustomer> =
        _selectedSimulatedCustomer.asStateFlow()

    private val _paymentSheetAllowsDelayedMethods = MutableStateFlow(true)
    val paymentSheetAllowsDelayedMethods: StateFlow<Boolean> =
        _paymentSheetAllowsDelayedMethods.asStateFlow()

    private val _paymentSheetGooglePayEnabled = MutableStateFlow(true)
    val paymentSheetGooglePayEnabled: StateFlow<Boolean> =
        _paymentSheetGooglePayEnabled.asStateFlow()

    private val _paymentSheetCollectFullAddress = MutableStateFlow(false)
    val paymentSheetCollectFullAddress: StateFlow<Boolean> =
        _paymentSheetCollectFullAddress.asStateFlow()

    private val _paymentSheetAllowsShippingAddress = MutableStateFlow(false)
    val paymentSheetAllowsShippingAddress: StateFlow<Boolean> =
        _paymentSheetAllowsShippingAddress.asStateFlow()

    private val _paymentSheetLayout =
        MutableStateFlow(PaymentSheet.PaymentMethodLayout.Automatic)
    val paymentSheetLayout: StateFlow<PaymentSheet.PaymentMethodLayout> =
        _paymentSheetLayout.asStateFlow()

    private val _paymentSheetSimulatedOutcome =
        MutableStateFlow(SimulatedPaymentSheetOutcome.COMPLETED)
    val paymentSheetSimulatedOutcome: StateFlow<SimulatedPaymentSheetOutcome> =
        _paymentSheetSimulatedOutcome.asStateFlow()

    private val _paymentSheetLiveClientSecret = MutableStateFlow("")
    val paymentSheetLiveClientSecret: StateFlow<String> =
        _paymentSheetLiveClientSecret.asStateFlow()

    private val _preparedPaymentSheetConfig =
        MutableStateFlow<StripePaymentSheetPreparedConfig?>(null)
    val preparedPaymentSheetConfig: StateFlow<StripePaymentSheetPreparedConfig?> =
        _preparedPaymentSheetConfig.asStateFlow()

    private val _isCreatingLivePaymentIntent = MutableStateFlow(false)
    val isCreatingLivePaymentIntent: StateFlow<Boolean> =
        _isCreatingLivePaymentIntent.asStateFlow()

    fun getStripeSdkEnvironmentBadge(): String = stripeTerminalProcessor.sdkEnvironmentBadge()

    fun getStripePublishableKeyHint(): String = stripeTerminalProcessor.maskedPublishableKeyHint()

    fun isStripePublishableKeyConfigured(): Boolean =
        stripeTerminalProcessor.resolvedPublishableKey() != null

    fun isStripeLivePaymentIntentReady(): Boolean =
        stripeTerminalProcessor.resolvedPublishableKey() != null &&
            stripePayoutGateway.isSecretKeyConfigured()

    fun initializeStripeTerminalSdk(context: Context): String {
        val key = stripeTerminalProcessor.ensurePaymentConfigurationInitialized(context)
        if (_preparedPaymentSheetConfig.value == null) {
            preparePaymentSheetConfiguration(context)
        }
        return key
    }

    fun selectSimulatedCustomer(customer: SimulatedCheckoutCustomer) {
        _selectedSimulatedCustomer.value = customer
        if (!customer.isGuest) {
            cardHolderName.value = customer.displayName
            selectedCountry.value = customer.countryName
            currencies.firstOrNull { it.code == customer.preferredCurrencyCode }?.let { currency ->
                selectCurrency(currency)
            }
        }
    }

    fun setPaymentSheetAllowsDelayedMethods(enabled: Boolean) {
        _paymentSheetAllowsDelayedMethods.value = enabled
        analyticsLogger.logPaymentSheetConfigChanged("allows_delayed_methods", enabled.toString())
    }

    fun setPaymentSheetGooglePayEnabled(enabled: Boolean) {
        _paymentSheetGooglePayEnabled.value = enabled
        analyticsLogger.logPaymentSheetConfigChanged("google_pay_enabled", enabled.toString())
    }

    fun setPaymentSheetCollectFullAddress(enabled: Boolean) {
        _paymentSheetCollectFullAddress.value = enabled
        analyticsLogger.logPaymentSheetConfigChanged("collect_full_address", enabled.toString())
    }

    fun setPaymentSheetAllowsShippingAddress(enabled: Boolean) {
        _paymentSheetAllowsShippingAddress.value = enabled
        analyticsLogger.logPaymentSheetConfigChanged("allows_shipping_address", enabled.toString())
    }

    fun setPaymentSheetLayout(layout: PaymentSheet.PaymentMethodLayout) {
        _paymentSheetLayout.value = layout
        analyticsLogger.logPaymentSheetConfigChanged("payment_method_layout", layout.name)
    }

    fun setPaymentSheetSimulatedOutcome(outcome: SimulatedPaymentSheetOutcome) {
        _paymentSheetSimulatedOutcome.value = outcome
        analyticsLogger.logPaymentSheetConfigChanged("simulated_outcome", outcome.name)
    }

    fun setPaymentSheetLiveClientSecret(secret: String) {
        _paymentSheetLiveClientSecret.value = secret
    }

    fun buildCurrentPaymentSheetRequest(): StripePaymentSheetSetupRequest {
        val curr = _selectedCurrency.value
        val usd = _amountUsd.value.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 49.99
        val rate = _liveRateMap.value[curr.code] ?: curr.exchangeRate
        val localized = usd * rate
        val customer = _selectedSimulatedCustomer.value
        val rail = _selectedPaymentRail.value ?: getPaymentRailsForCurrency(curr.code).first()
        return StripePaymentSheetSetupRequest(
            merchantDisplayName = "GlobalMarket Pro",
            amountUsd = usd,
            currencyCode = curr.code,
            exchangeRate = rate,
            localizedAmountMajor = localized,
            customerProfile = customer,
            overrideCustomerName = cardHolderName.value.ifBlank { null },
            overrideCustomerEmail = customer.email.ifBlank { null },
            overrideCountryName = selectedCountry.value.ifBlank { null },
            allowsDelayedPaymentMethods = _paymentSheetAllowsDelayedMethods.value,
            allowsShippingAddress = _paymentSheetAllowsShippingAddress.value,
            enableGooglePay = _paymentSheetGooglePayEnabled.value,
            collectFullAddress = _paymentSheetCollectFullAddress.value,
            paymentMethodLayout = _paymentSheetLayout.value,
            customClientSecret = _paymentSheetLiveClientSecret.value,
            preferredRailId = rail.id
        )
    }

    fun preparePaymentSheetConfiguration(context: Context?): StripePaymentSheetPreparedConfig {
        val request = buildCurrentPaymentSheetRequest()
        val prepared = StripePaymentSheetConfigFactory.buildPreparedConfig(
            context = context,
            processor = stripeTerminalProcessor,
            request = request
        )
        _preparedPaymentSheetConfig.value = prepared
        return prepared
    }

    fun runSimulatedPaymentSheetCheckout(
        context: Context?,
        simulateNetworkDelayMs: Long = 220L
    ) {
        viewModelScope.launch {
            _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.ValidatingInput
            val request = buildCurrentPaymentSheetRequest()
            val prepared = StripePaymentSheetConfigFactory.buildPreparedConfig(
                context = context,
                processor = stripeTerminalProcessor,
                request = request
            )
            _preparedPaymentSheetConfig.value = prepared

            _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.TokenizingWithStripeSdk(
                railLabel = "PaymentSheet (${prepared.customerId ?: "Guest"})",
                currencyCode = prepared.currencyCode
            )
            if (simulateNetworkDelayMs > 0L) {
                delay(simulateNetworkDelayMs)
            }

            val step = StripePaymentSheetConfigFactory.simulateCustomerCheckout(
                request = request,
                prepared = prepared,
                outcome = _paymentSheetSimulatedOutcome.value
            )
            applyPaymentSheetExecutionStep(step, simulateNetworkDelayMs)
        }
    }

    fun createAndPresentLivePaymentSheet(
        context: Context?,
        onPresentLivePaymentSheet: (StripePaymentSheetPreparedConfig, String) -> Unit
    ) {
        if (_isCreatingLivePaymentIntent.value) return
        viewModelScope.launch {
            _isCreatingLivePaymentIntent.value = true
            _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.ValidatingInput
            val request = buildCurrentPaymentSheetRequest()
            val prepared = StripePaymentSheetConfigFactory.buildPreparedConfig(
                context = context,
                processor = stripeTerminalProcessor,
                request = request
            )
            _preparedPaymentSheetConfig.value = prepared

            val existingSecret = _paymentSheetLiveClientSecret.value.trim()
            if (StripePaymentSheetConfigFactory.isLikelyLivePaymentIntentClientSecret(existingSecret)) {
                _isCreatingLivePaymentIntent.value = false
                _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.ConfirmingPaymentIntent(
                    paymentIntentId = existingSecret.substringBefore("_secret_")
                )
                onPresentLivePaymentSheet(prepared, existingSecret)
                return@launch
            }

            _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.TokenizingWithStripeSdk(
                railLabel = "Stripe PaymentIntent (${prepared.currencyCode})",
                currencyCode = prepared.currencyCode
            )
            val customerEmail = prepared.defaultBillingDetails.email?.takeIf { it.isNotBlank() }
            val result = stripePayoutGateway.createPaymentIntent(
                amountMinor = prepared.minorUnits,
                currencyCode = prepared.currencyCode,
                description = "GlobalMarket Pro POS (${prepared.configDigest})",
                receiptEmail = customerEmail,
                idempotencyKey = UUID.randomUUID().toString()
            )
            _isCreatingLivePaymentIntent.value = false
            when (result) {
                is StripePayoutApiResult.Success -> {
                    _paymentSheetLiveClientSecret.value = result.data.clientSecret
                    val updatedPrepared = preparePaymentSheetConfiguration(context)
                    _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.ConfirmingPaymentIntent(
                        paymentIntentId = result.data.paymentIntentId
                    )
                    onPresentLivePaymentSheet(updatedPrepared, result.data.clientSecret)
                }
                is StripePayoutApiResult.MissingApiKey -> {
                    _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Failed(
                        errorCode = "missing_secret_key",
                        message = "STRIPE_PUBLISHABLE_KEY is active, but creating a live PaymentIntent requires STRIPE_SECRET_KEY in AI Studio Secrets (or paste a backend client_secret).",
                        isRetryable = true
                    )
                }
                is StripePayoutApiResult.ApiError -> {
                    _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Failed(
                        errorCode = result.stripeErrorCode ?: "payment_intent_error",
                        message = result.message,
                        isRetryable = true
                    )
                }
            }
        }
    }

    fun onNativePaymentSheetResult(
        result: PaymentSheetResult,
        simulateNetworkDelayMs: Long = 0L
    ) {
        val request = buildCurrentPaymentSheetRequest()
        val prepared = _preparedPaymentSheetConfig.value
            ?: StripePaymentSheetConfigFactory.buildPreparedConfig(
                context = null,
                processor = stripeTerminalProcessor,
                request = request
            )
        viewModelScope.launch {
            val step = StripePaymentSheetConfigFactory.mapPaymentSheetResultToStep(
                result = result,
                request = request,
                prepared = prepared
            )
            applyPaymentSheetExecutionStep(step, simulateNetworkDelayMs)
        }
    }

    private suspend fun applyPaymentSheetExecutionStep(
        step: StripeTerminalExecutionStep,
        simulateNetworkDelayMs: Long
    ) {
        when (step) {
            is StripeTerminalExecutionStep.Requires3dsAuthentication -> {
                _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Requires3dsAction(
                    challenge = step.challenge
                )
            }
            is StripeTerminalExecutionStep.Settled -> {
                _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.ConfirmingPaymentIntent(
                    paymentIntentId = step.receipt.paymentIntentId
                )
                if (simulateNetworkDelayMs > 0L) {
                    delay(simulateNetworkDelayMs / 2)
                }
                persistStripeTerminalReceipt(step.receipt)
                clearTransientCardInputs()
                _isSubscribed.value = true
                _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Succeeded(step.receipt)
            }
            is StripeTerminalExecutionStep.Declined -> {
                _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Failed(
                    errorCode = step.errorCode,
                    message = step.message,
                    isRetryable = step.isRetryable
                )
                analyticsLogger.logTerminalPaymentFailed(
                    errorCode = step.errorCode,
                    currencyCode = _selectedCurrency.value.code,
                    flow = "payment_sheet"
                )
            }
        }
    }

    fun openCheckout(openPaymentSheetTab: Boolean = false) {
        _openCheckoutToPaymentSheet.value = openPaymentSheetTab
        _isCheckoutVisible.value = true
        _paymentSuccess.value = false
        _isProcessing.value = false
        _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Idle
        analyticsLogger.logTerminalCheckoutOpened(
            entryTab = if (openPaymentSheetTab) "payment_sheet" else "card_or_rail",
            currencyCode = _selectedCurrency.value.code,
            amountUsd = _amountUsd.value.toDoubleOrNull() ?: 49.99,
            cartItemCount = _terminalCartItems.value.sumOf { it.quantity }
        )
    }

    fun openPaymentSheetCheckout() {
        openCheckout(openPaymentSheetTab = true)
    }

    fun closeCheckout() {
        _isCheckoutVisible.value = false
        _openCheckoutToPaymentSheet.value = false
        clearTransientCardInputs()
        _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Idle
    }

    fun resetStripeTerminalCheckout() {
        clearTransientCardInputs()
        _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Idle
    }

    private fun clearTransientCardInputs() {
        cardNumber.value = ""
        expiryDate.value = ""
        cvv.value = ""
    }

    fun startStripeTerminalPayment(
        context: Context?,
        request: StripeTerminalPaymentRequest,
        simulateNetworkDelayMs: Long = 260L
    ) {
        viewModelScope.launch {
            _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.ValidatingInput
            val prepared = stripeTerminalProcessor.prepareStripeSdkParams(context, request)
            if (prepared is StripeSdkPreparationOutcome.ValidationFailed) {
                _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Failed(
                    errorCode = prepared.errorCode,
                    message = prepared.message,
                    isRetryable = true
                )
                return@launch
            }

            val readyParams = prepared as StripeSdkPreparationOutcome.Ready
            _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.TokenizingWithStripeSdk(
                railLabel = request.railName,
                currencyCode = request.targetCurrencyCode
            )
            analyticsLogger.logAddPaymentInfo(
                currencyCode = request.targetCurrencyCode,
                amountLocalized = request.localizedAmountMajor,
                paymentMethodCode = readyParams.stripeMethodCode,
                railName = request.railName
            )
            if (simulateNetworkDelayMs > 0L) {
                delay(simulateNetworkDelayMs)
            }

            when (val step = stripeTerminalProcessor.executeLocalizedSimulation(request, readyParams)) {
                is StripeTerminalExecutionStep.Requires3dsAuthentication -> {
                    clearTransientCardInputs()
                    _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Requires3dsAction(
                        challenge = step.challenge
                    )
                    analyticsLogger.log3dsChallengeOutcome(
                        outcome = "challenge_required",
                        currencyCode = request.targetCurrencyCode,
                        railName = request.railName
                    )
                }
                is StripeTerminalExecutionStep.Settled -> {
                    _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.ConfirmingPaymentIntent(
                        paymentIntentId = step.receipt.paymentIntentId
                    )
                    if (simulateNetworkDelayMs > 0L) {
                        delay(simulateNetworkDelayMs / 2)
                    }
                    persistStripeTerminalReceipt(step.receipt)
                    clearTransientCardInputs()
                    _isSubscribed.value = true
                    _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Succeeded(step.receipt)
                }
                is StripeTerminalExecutionStep.Declined -> {
                    _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Failed(
                        errorCode = step.errorCode,
                        message = step.message,
                        isRetryable = step.isRetryable
                    )
                    analyticsLogger.logTerminalPaymentFailed(
                        errorCode = step.errorCode,
                        currencyCode = request.targetCurrencyCode,
                        flow = "stripe_terminal"
                    )
                }
            }
        }
    }

    fun completeSimulated3dsChallenge(simulateNetworkDelayMs: Long = 240L) {
        val currentState = _stripeTerminalCheckoutState.value
        val challenge = (currentState as? StripeTerminalCheckoutState.Requires3dsAction)?.challenge ?: return

        viewModelScope.launch {
            _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.ConfirmingPaymentIntent(
                paymentIntentId = challenge.paymentIntentId
            )
            if (simulateNetworkDelayMs > 0L) {
                delay(simulateNetworkDelayMs)
            }
            val receipt = stripeTerminalProcessor.complete3dsChallenge(challenge)
            analyticsLogger.log3dsChallengeOutcome(
                outcome = "completed",
                currencyCode = receipt.currencyCode,
                railName = receipt.railName
            )
            persistStripeTerminalReceipt(receipt)
            clearTransientCardInputs()
            _isSubscribed.value = true
            _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Succeeded(receipt)
        }
    }

    fun cancelOrFailSimulated3dsChallenge(cancelledByUser: Boolean = true) {
        val currentState = _stripeTerminalCheckoutState.value
        val challenge = (currentState as? StripeTerminalCheckoutState.Requires3dsAction)?.challenge ?: return
        clearTransientCardInputs()
        val errorCode = if (cancelledByUser) "authentication_canceled" else "authentication_failed"
        analyticsLogger.log3dsChallengeOutcome(
            outcome = errorCode,
            currencyCode = challenge.currencyCode,
            railName = challenge.railName
        )
        _stripeTerminalCheckoutState.value = StripeTerminalCheckoutState.Failed(
            errorCode = errorCode,
            message = if (cancelledByUser) {
                "3DS2 / SCA verification was canceled before authorization. No funds were captured."
            } else {
                "Strong Customer Authentication failed during issuer verification."
            },
            isRetryable = true
        )
    }

    private suspend fun persistStripeTerminalReceipt(receipt: StripeTerminalReceipt) {
        val cartSnapshot = _terminalCartItems.value
        val skuSummary = buildCartSummarySuffix(cartSnapshot)
        val totalItemCount = cartSnapshot.sumOf { it.quantity }.takeIf { it > 0 } ?: 1
        val finalItemsSummary = if (skuSummary.isNotBlank()) skuSummary else receipt.itemsSummary
        val primarySku = cartSnapshot.firstOrNull()?.sku ?: "STRIPE-${receipt.currencyCode}"
        val paymentMethodTag = if (receipt.stripeMethodCode == "card") "CARD" else receipt.stripeMethodCode.uppercase(java.util.Locale.US)
        val safeMaskedToken = "${receipt.cardBrand} •••• ${receipt.last4}"

        val txEntity = TransactionEntity(
            amountInUsd = receipt.amountUsd,
            targetCurrency = receipt.currencyCode,
            convertedAmount = receipt.localizedAmountMajor,
            customerName = receipt.customerName,
            country = receipt.countryName,
            timestamp = receipt.settledAtMs,
            stripeSubscriptionId = receipt.paymentIntentId
        )
        val logEntity = TransactionLogEntity(
            logType = "PAYMENT",
            title = "Stripe SDK ${receipt.railName} (${receipt.currencyCode})",
            barcodeOrRawValue = "STRIPE_SDK:${receipt.currencyCode}:${receipt.minorUnits}:${receipt.paymentMethodId}",
            barcodeFormat = "STRIPE_SDK",
            amount = receipt.localizedAmountMajor,
            currencyCode = receipt.currencyCode,
            amountInUsd = receipt.amountUsd,
            customerOrRecipient = receipt.customerName,
            country = receipt.countryName,
            paymentMethod = paymentMethodTag,
            status = "SETTLED",
            referenceCode = receipt.referenceCode,
            timestamp = receipt.settledAtMs,
            notes = "PI ${receipt.paymentIntentId} | PM ${receipt.paymentMethodId} | $safeMaskedToken | ${receipt.scaStatus} | Minor ${receipt.minorUnits}" +
                if (skuSummary.isNotBlank()) " | SKUs: $skuSummary" else ""
        )
        val salesEntity = SalesTransactionEntity(
            transactionReference = receipt.paymentIntentId,
            timestamp = receipt.settledAtMs,
            customerName = receipt.customerName,
            subtotalAmount = receipt.localizedAmountMajor,
            totalAmount = receipt.localizedAmountMajor,
            currency = receipt.currencyCode,
            amountInUsd = receipt.amountUsd,
            exchangeRate = receipt.exchangeRate,
            paymentMethod = paymentMethodTag,
            paymentStatus = "COMPLETED",
            terminalId = receipt.terminalId,
            cashierName = _userProfile.value.name,
            itemCount = totalItemCount,
            itemsSummary = "$finalItemsSummary ($safeMaskedToken)",
            receiptNumber = receipt.referenceCode,
            notes = "Stripe SDK (${receipt.stripeMethodCode}) | ${receipt.scaStatus} | Idempotency ${receipt.idempotencyKey.take(8)}"
        )
        val terminalLog = TerminalTransactionLogEntity(
            terminalId = receipt.terminalId,
            transactionType = "SALE",
            productName = finalItemsSummary,
            productSku = primarySku,
            quantity = totalItemCount,
            unitPrice = receipt.localizedAmountMajor,
            totalAmount = receipt.localizedAmountMajor,
            currencyCode = receipt.currencyCode,
            amountInUsd = receipt.amountUsd,
            paymentMethod = paymentMethodTag,
            paymentRail = receipt.railName,
            customerName = receipt.customerName,
            status = "COMPLETED",
            referenceCode = receipt.referenceCode,
            timestamp = receipt.settledAtMs,
            notes = "Stripe PI ${receipt.paymentIntentId} | $safeMaskedToken | ${receipt.scaStatus}"
        )

        repository.insert(txEntity)
        repository.insertLog(logEntity)
        repository.insertSalesTransaction(salesEntity)
        repository.insertTerminalLog(terminalLog)
        commitTerminalCartSettlement(cartSnapshot)
        analyticsLogger.logTerminalPurchaseSettled(
            transactionId = receipt.paymentIntentId,
            currencyCode = receipt.currencyCode,
            localizedAmount = receipt.localizedAmountMajor,
            amountUsd = receipt.amountUsd,
            paymentMethodCode = receipt.stripeMethodCode,
            railName = receipt.railName,
            cartItemCount = totalItemCount
        )

        firestoreRepository?.let { firestoreRepo ->
            try {
                firestoreRepo.recordTransactionLog(
                    FirestoreCloudTransactionLog(
                        userId = firestoreRepo.requireUserId(),
                        logId = receipt.referenceCode,
                        logType = "PAYMENT",
                        title = "Stripe SDK ${receipt.railName} (${receipt.currencyCode})",
                        amount = receipt.localizedAmountMajor,
                        currencyCode = receipt.currencyCode,
                        referenceCode = receipt.referenceCode,
                        customerOrRecipient = receipt.customerName,
                        status = "SETTLED"
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _cloudSyncError.value = e.localizedMessage
            }
        }
    }

    fun openQrPayment() {
        _isQrPaymentVisible.value = true
    }

    fun closeQrPayment() {
        _isQrPaymentVisible.value = false
    }

    fun confirmQrPayment(
        customerName: String = "Mobile Wallet Customer",
        country: String? = null
    ) {
        val rawAmount = _amountUsd.value.toDoubleOrNull() ?: 49.99
        val targetCurr = _selectedCurrency.value
        val converted = rawAmount * targetCurr.exchangeRate
        val finalCountry = country ?: targetCurr.defaultCountry
        val refCode = "QR-${(10000..99999).random()}"

        viewModelScope.launch {
            val entity = TransactionEntity(
                amountInUsd = rawAmount,
                targetCurrency = targetCurr.code,
                convertedAmount = converted,
                customerName = customerName,
                country = finalCountry,
                timestamp = System.currentTimeMillis(),
                stripeSubscriptionId = "qr_wallet_${refCode}_${(1000..9999).random()}"
            )
            val logEntity = TransactionLogEntity(
                logType = "PAYMENT",
                title = "Mobile Wallet QR Payment",
                barcodeOrRawValue = "https://glaba.pro/pay?m=org_6RsNhnGbSQ3s7rFPAoYfQjA&c=${targetCurr.code}&amt=${String.format(java.util.Locale.US, "%.2f", converted)}&ref=$refCode",
                barcodeFormat = "QR_CODE",
                amount = converted,
                currencyCode = targetCurr.code,
                amountInUsd = rawAmount,
                customerOrRecipient = customerName,
                country = finalCountry,
                paymentMethod = "MOBILE_WALLET_QR",
                status = "COMPLETED",
                referenceCode = refCode,
                notes = "Customer scanned and paid terminal total QR code"
            )
            repository.insert(entity)
            repository.insertLog(logEntity)
            _isSubscribed.value = true

            firestoreRepository?.let { firestoreRepo ->
                try {
                    firestoreRepo.recordTransactionLog(
                        FirestoreCloudTransactionLog(
                            userId = firestoreRepo.requireUserId(),
                            logId = refCode,
                            logType = "PAYMENT",
                            title = "Mobile Wallet QR Payment",
                            amount = converted,
                            currencyCode = targetCurr.code,
                            referenceCode = refCode,
                            customerOrRecipient = customerName,
                            status = "COMPLETED"
                        )
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _cloudSyncError.value = e.localizedMessage
                }
            }
        }
    }

    fun openShareModal(campaign: MarketingCampaign? = null) {
        if (campaign != null) {
            _selectedCampaign.value = campaign
        }
        _isShareModalOpen.value = true
    }

    fun closeShareModal() {
        _isShareModalOpen.value = false
    }

    fun selectCampaign(campaign: MarketingCampaign) {
        _selectedCampaign.value = campaign
    }

    fun updateProfile(name: String, email: String, organization: String) {
        val current = _userProfile.value
        updateClientInfoAndSync(
            name = name,
            email = email,
            phone = current.phone,
            organization = organization,
            country = current.country,
            currency = current.currency
        )
    }

    fun toggleTwoFactor(enabled: Boolean) {
        _userProfile.value = _userProfile.value.copy(isTwoFactorEnabled = enabled)
    }

    fun toggleAutoConvert(enabled: Boolean) {
        _userProfile.value = _userProfile.value.copy(autoConvertPayouts = enabled)
    }

    fun toggleNotifications(enabled: Boolean) {
        _userProfile.value = _userProfile.value.copy(emailNotifications = enabled)
    }

    fun toggleSubscriptionStatus() {
        _isSubscribed.value = !_isSubscribed.value
    }

    fun performSimulatedPayment() {
        val rawAmount = _amountUsd.value.toDoubleOrNull() ?: 49.99
        val targetCurr = _selectedCurrency.value
        val effectiveRate = _liveRateMap.value[targetCurr.code] ?: targetCurr.exchangeRate
        val converted = rawAmount * effectiveRate

        viewModelScope.launch {
            _isProcessing.value = true
            delay(2000) // Simulated processing latency
            _isProcessing.value = false
            _paymentSuccess.value = true
            _isSubscribed.value = true

            // Save transaction to local Room database
            val transaction = TransactionEntity(
                amountInUsd = rawAmount,
                targetCurrency = targetCurr.code,
                convertedAmount = converted,
                customerName = if (cardHolderName.value.isBlank()) "John Doe" else cardHolderName.value,
                country = selectedCountry.value,
                stripeSubscriptionId = "sub_" + (100000..999999).random() + "org_6RsNhnGbSQ3s7rFPAoYfQjA"
            )
            val logEntity = TransactionLogEntity(
                logType = "PAYMENT",
                title = "Terminal Card Payment",
                barcodeOrRawValue = null,
                barcodeFormat = null,
                amount = converted,
                currencyCode = targetCurr.code,
                amountInUsd = rawAmount,
                customerOrRecipient = if (cardHolderName.value.isBlank()) "John Doe" else cardHolderName.value,
                country = selectedCountry.value,
                paymentMethod = "CARD",
                status = "COMPLETED",
                referenceCode = "POS-" + (100000..999999).random(),
                notes = "In-store POS card transaction"
            )
            repository.insert(transaction)
            repository.insertLog(logEntity)

            delay(2000) // Keep success showing briefly before closing
            _isCheckoutVisible.value = false
            _paymentSuccess.value = false
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearAll()
            repository.clearAllLogs()
            repository.clearAllHistoryRecords()
            repository.clearAllPayoutWires()
            repository.clearAllSimulatedPayments()
            repository.clearAllTerminalLogs()
            repository.clearAllSalesTransactions()
            _isSubscribed.value = false
        }
    }
}

class GlobalMarketViewModelFactory(
    private val repository: TransactionRepository,
    private val firestoreRepository: com.example.data.FirestoreRepository? = null,
    private val enterpriseAiRepository: EnterpriseAiRepository = FirebaseEnterpriseAiRepository(),
    private val customerPortalService: StripeCustomerPortalService = StripeCustomerPortalService(),
    private val simulatorSecurityGateway: SimulatorSecurityGateway = AndroidSimulatorSecurityGateway(),
    private val departmentAiAnalyzer: DepartmentAiAnalyzer = FirebaseDepartmentAiAnalyzer()
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(GlobalMarketViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return GlobalMarketViewModel(
                repository = repository,
                firestoreRepository = firestoreRepository,
                enterpriseAiRepository = enterpriseAiRepository,
                customerPortalService = customerPortalService,
                simulatorSecurityGateway = simulatorSecurityGateway,
                departmentAiAnalyzer = departmentAiAnalyzer
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
