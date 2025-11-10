#!/bin/bash
set -euo pipefail

# --- Fake AWS credentials for LocalStack ---
export AWS_ACCESS_KEY_ID=test
export AWS_SECRET_ACCESS_KEY=test
export AWS_DEFAULT_REGION=us-east-1
export AWS_EC2_METADATA_DISABLED=true

ENDPOINT="http://localhost:4566"
BUCKET="my-local-bucket"
STACK="patient-management"
TEMPLATE_PATH="./cdk.out/localstack.template.json"
S3_KEY="template.json"

echo "Checking S3 bucket..."
if ! aws --endpoint-url=$ENDPOINT s3 ls "s3://$BUCKET" >/dev/null 2>&1; then
  echo "Creating bucket: $BUCKET ..."
  aws --endpoint-url=$ENDPOINT s3 mb "s3://$BUCKET"
fi

echo "Uploading CloudFormation template to S3..."
aws --endpoint-url=$ENDPOINT s3 cp "$TEMPLATE_PATH" "s3://$BUCKET/$S3_KEY"

TEMPLATE_URL="http://s3.localhost.localstack.cloud:4566/$BUCKET/$S3_KEY"

echo "Deploying CloudFormation stack using S3 template..."
if aws --endpoint-url=$ENDPOINT cloudformation describe-stacks --stack-name "$STACK" >/dev/null 2>&1; then
  echo "Stack exists, updating..."
  aws --endpoint-url=$ENDPOINT cloudformation update-stack \
      --stack-name "$STACK" \
      --template-url "$TEMPLATE_URL" \
      --capabilities CAPABILITY_IAM CAPABILITY_NAMED_IAM || echo "No updates to apply."
else
  echo "Creating new stack..."
  aws --endpoint-url=$ENDPOINT cloudformation create-stack \
      --stack-name "$STACK" \
      --template-url "$TEMPLATE_URL" \
      --capabilities CAPABILITY_IAM CAPABILITY_NAMED_IAM
fi

echo "Stack deployment complete!"
aws --endpoint-url=$ENDPOINT cloudformation describe-stacks --stack-name "$STACK" --query "Stacks[0].StackStatus"

echo "Checking Load Balancer (if any)..."
aws --endpoint-url=$ENDPOINT elbv2 describe-load-balancers \
    --query "LoadBalancers[0].DNSName" --output text || echo "No load balancer found."