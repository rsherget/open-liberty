-include= ~${workspace}/cnf/resources/bnd/feature.props
symbolicName=com.ibm.websphere.appserver.vault-1.0
WLP-DisableAllFeatures-OnConflict: false
visibility=public
singleton=true
IBM-ShortName: vault-1.0
Subsystem-Name: HashiCorp Vault Integration 1.0
IBM-API-Package: com.ibm.ws.config.xml; type="internal"
-bundles=com.ibm.ws.config.vault; start-phase:=SERVICE_EARLY
kind=ga
edition=core
WLP-InstantOn-Enabled: true